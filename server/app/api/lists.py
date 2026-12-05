"""Lists: create, read, rename, delete, and the long-polling event feed."""

import asyncio
import time

from fastapi import APIRouter, Depends, HTTPException, Request

from .. import codes
from ..store import DAY, Conflict, ListRow
from .deps import HOUR, Context, client_ip, current_list, get_ctx, writable_list
from .errors import list_not_found, rate_limited
from .schemas import NameIn
from .text import list_name

router = APIRouter()


@router.post("/lists", status_code=201)
async def create_list(body: NameIn, request: Request, ctx: Context = Depends(get_ctx)):
    """New list; the answer carries its code - the only time the server
    knows it in clear (only its hash is stored)."""
    name = list_name(body.name)
    ip = client_ip(request)
    s = ctx.settings
    limits = (("create_hour", s.rate_create_per_hour, HOUR), ("create_day", s.rate_create_per_day, DAY))
    # Check both before taking from either: a request denied by the daily
    # limit must not use up the hourly one.
    for bucket, limit, per in limits:
        retry = ctx.limiter.peek(bucket, ip, limit, per)
        if retry is not None:
            raise rate_limited(retry)
    for bucket, limit, per in limits:
        ctx.limiter.hit(bucket, ip, limit, per)
    # 128 random bits: a collision is practically impossible, but the
    # unique index would turn one into a Conflict - just draw again.
    for _ in range(3):
        norm = codes.generate_normalized()
        try:
            await ctx.store.create_list(codes.hash_code(norm), name, int(time.time()))
        except Conflict:
            continue
        return {"code": codes.format(norm), "name": name}
    raise HTTPException(status_code=500, detail="could not create list")


@router.get("/list")
async def get_list(row: ListRow = Depends(current_list), ctx: Context = Depends(get_ctx)):
    # Items and revision come from one snapshot (see store.get_list).
    name, items, photos, revision = await ctx.store.get_list(row.id)
    return {"name": name, "items": items, "photos": photos, "revision": revision}


@router.patch("/list")
async def rename_list(
    body: NameIn, row: ListRow = Depends(writable_list), ctx: Context = Depends(get_ctx)
):
    name = list_name(body.name)
    revision = await ctx.store.rename(row.id, name)
    ctx.notifier.notify(row.id)
    return {"name": name, "revision": revision}


@router.delete("/list")
async def delete_list(row: ListRow = Depends(writable_list), ctx: Context = Depends(get_ctx)):
    """Delete the whole list for everyone who has its code (items, photos,
    remembered photos). Cannot be undone. Open apps get list_not_found."""
    await ctx.store.delete_list(row.id)
    # Rows are committed away first, files after (see cleanup.run_once).
    await asyncio.to_thread(ctx.store.remove_list_dirs, [row.id])
    # Waiting /events requests re-read the revision, get None and answer 404.
    ctx.notifier.notify(row.id)
    return {"ok": True}


@router.get("/events")
async def events(since: int = 0, row: ListRow = Depends(current_list), ctx: Context = Depends(get_ctx)):
    """Long polling: returns {revision} once it is > since, or after
    SHOPPINGLIST_LONG_POLL_SECONDS; 404 when the list vanished meanwhile."""
    revision = await ctx.notifier.wait(
        row.id, since, lambda: ctx.store.revision(row.id), ctx.settings.long_poll_seconds
    )
    if revision is None:
        raise list_not_found()
    return {"revision": revision}

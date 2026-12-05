"""Photos: upload, thumbnails, the remembered library, and serving the files."""

import asyncio
import os
import time
import uuid

from fastapi import APIRouter, Depends, HTTPException, Request
from fastapi.responses import FileResponse

from ..config import MAX_IMAGE_BYTES, MAX_THUMB_BYTES
from ..emojis import resolve
from ..store import ListRow
from .deps import HOUR, Context, current_list, get_ctx, writable_list
from .errors import label_required, rate_limited
from .schemas import LabelIn
from .text import MAX_TEXT_LENGTH, check_length, normalize, normalize_author, resolve_text
from .uploads import read_jpeg, write_file

router = APIRouter()


@router.post("/photos")
async def add_photo(
    request: Request,
    text: str = "",
    author: str | None = None,
    persist: bool = False,
    row: ListRow = Depends(writable_list),
    ctx: Context = Depends(get_ctx),
):
    """Photo item: raw JPEG body (Content-Type image/jpeg), optional caption.

    The server takes the image as it comes (size and JPEG signature only):
    clients send it without metadata. persist=true remembers the photo with
    the caption as label; over SHOPPINGLIST_MAX_PERSISTENT_PHOTOS the item
    is still created, just not remembered (photo_limit_reached).
    """
    retry = ctx.limiter.hit("photos", str(row.id), ctx.settings.rate_photos_per_hour, HOUR)
    if retry is not None:
        raise rate_limited(retry)
    caption, caption_emoji = resolve_text(text)
    check_length(caption)
    if persist and not caption:
        raise label_required()
    data = await read_jpeg(request, MAX_IMAGE_BYTES)
    name = f"{uuid.uuid4().hex}.jpg"
    await asyncio.to_thread(write_file, ctx.store.image_path(row.id, name), data)
    try:
        item, revision, limit_reached = await ctx.store.add_photo(
            row.id, caption, caption_emoji, normalize_author(author), name, int(time.time()),
            persist=persist, max_persistent=ctx.settings.max_persistent_photos,
        )
    except BaseException:
        await ctx.store.drop_uncommitted_files([(row.id, name)])
        raise
    ctx.notifier.notify(row.id)
    return {
        "created": [item], "skipped": 0, "revision": revision,
        "photo_limit_reached": limit_reached,
    }


@router.put("/photos/{photo_id}/thumb")
async def put_thumb(
    photo_id: int, request: Request, row: ListRow = Depends(writable_list),
    ctx: Context = Depends(get_ctx),
):
    """Thumbnail of a photo (raw JPEG, once per photo - 409 afterwards)."""
    data = await read_jpeg(request, MAX_THUMB_BYTES)
    # Written under a temporary name and moved into place inside the
    # transaction that records it: a second upload never overwrites a
    # thumbnail, and a failed move records none.
    tmp = ctx.store.thumb_path(row.id, f"{uuid.uuid4().hex}.jpg").with_suffix(".tmp")
    await asyncio.to_thread(write_file, tmp, data)
    try:
        _, revision = await ctx.store.set_thumb(
            row.id, photo_id, place=lambda name: os.replace(tmp, ctx.store.thumb_path(row.id, name))
        )
    finally:
        await asyncio.to_thread(tmp.unlink, missing_ok=True)
    ctx.notifier.notify(row.id)
    return {"ok": True, "revision": revision}


@router.patch("/photos/{photo_id}")
async def rename_photo(
    photo_id: int, body: LabelIn, row: ListRow = Depends(writable_list),
    ctx: Context = Depends(get_ctx),
):
    """Rename a remembered photo and every item that uses it. The label is
    resolved like item text: a typed emoji wins, else the automatic one;
    it is stored as emoji + text."""
    label = normalize(body.label)
    if not 1 <= len(label) <= MAX_TEXT_LENGTH:
        raise HTTPException(
            status_code=400, detail=f"label must be 1-{MAX_TEXT_LENGTH} characters"
        )
    text, emoji = resolve(label)
    photo, revision = await ctx.store.rename_photo(row.id, photo_id, text, emoji)
    ctx.notifier.notify(row.id)
    return {"photo": photo, "revision": revision}


@router.delete("/photos/{photo_id}")
async def forget_photo(
    photo_id: int, row: ListRow = Depends(writable_list), ctx: Context = Depends(get_ctx)
):
    """Remove a photo from the library; items keep it."""
    revision = await ctx.store.forget_photo(row.id, photo_id, int(time.time()))
    ctx.notifier.notify(row.id)
    return {"ok": True, "revision": revision}


@router.get("/images/{name}")
async def get_image(
    name: str, size: str = "full", row: ListRow = Depends(current_list),
    ctx: Context = Depends(get_ctx),
):
    """Photo of this list; size=thumb = its thumbnail, or the full image as
    long as there is none."""
    if size not in ("full", "thumb"):
        raise HTTPException(status_code=400, detail="size must be full or thumb")
    # Looked up in this list only: other lists' photos are unreachable, and
    # only generated names pass.
    has_thumb = await ctx.store.photo_file(row.id, name)
    if has_thumb is None:
        raise HTTPException(status_code=404, detail="image not found")
    path = ctx.store.image_path(row.id, name)
    if size == "thumb":
        thumb = ctx.store.thumb_path(row.id, name)
        if has_thumb and await asyncio.to_thread(thumb.is_file):
            path = thumb
    if not await asyncio.to_thread(path.is_file):
        raise HTTPException(status_code=404, detail="image not found")
    return FileResponse(path, media_type="image/jpeg", headers={"Cache-Control": "no-store"})

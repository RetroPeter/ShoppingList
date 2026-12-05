"""Share bundles: several lists behind one link."""

import time

from fastapi import APIRouter, Depends, Header, HTTPException, Request

from .. import bundles, codes
from ..store import DAY, Conflict
from .deps import HOUR, MINUTE, Context, client_ip, get_ctx
from .errors import bundle_not_found, list_not_found, rate_limited
from .schemas import BundleIn

MAX_BUNDLE_LISTS = 20

router = APIRouter()


@router.post("/bundles", status_code=201)
async def create_bundle(body: BundleIn, request: Request, ctx: Context = Depends(get_ctx)):
    """Several lists behind one link. The codes come in the body (never a
    URL); the answer's token goes into the link fragment ``#b<token>``."""
    norms = list(dict.fromkeys(codes.normalize(c) or "" for c in body.codes))
    if not 2 <= len(norms) <= MAX_BUNDLE_LISTS:
        raise HTTPException(status_code=422, detail="bundle_size")
    ip = client_ip(request)
    retry = ctx.limiter.hit("bundles", ip, ctx.settings.rate_bundles_per_hour, HOUR)
    if retry is not None:
        raise rate_limited(retry)
    names = await ctx.store.list_names([codes.hash_code(n) for n in norms if n])
    if "" in norms or len(names) != len(norms):
        retry = ctx.limiter.hit("not_found", ip, ctx.settings.rate_not_found_per_minute, MINUTE)
        if retry is not None:
            raise rate_limited(retry)
        raise list_not_found()
    now = int(time.time())
    expires = now + ctx.settings.bundle_days * DAY
    for _ in range(3):
        token = bundles.generate()
        try:
            await ctx.store.create_bundle(bundles.token_hash(token), bundles.seal(token, norms), now, expires)
        except Conflict:
            continue
        return {"token": token}
    raise HTTPException(status_code=500, detail="could not create bundle")


@router.get("/bundle")
async def get_bundle(
    request: Request,
    ctx: Context = Depends(get_ctx),
    token: str | None = Header(default=None, alias="X-ShoppingList-Bundle"),
):
    """Lists of a bundle that still exist, in the order they were shared.
    Reading does not count as list access."""
    norm = codes.normalize(token or "")
    payload = await ctx.store.find_bundle(bundles.token_hash(norm), int(time.time())) if norm else None
    found: list[dict] = []
    if norm and payload is not None:
        try:
            norms = bundles.unseal(norm, payload)
        except ValueError:
            norms = []
        names = await ctx.store.list_names([codes.hash_code(n) for n in norms])
        found = [
            {"code": codes.format(n), "name": names[codes.hash_code(n)]}
            for n in norms if codes.hash_code(n) in names
        ]
    if not found:
        retry = ctx.limiter.hit(
            "not_found", client_ip(request), ctx.settings.rate_not_found_per_minute, MINUTE
        )
        if retry is not None:
            raise rate_limited(retry)
        raise bundle_not_found()
    return {"lists": found}

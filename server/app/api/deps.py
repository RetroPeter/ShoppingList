"""Per-app context and the dependencies that find (and rate-limit) the list of a request."""

import time
from dataclasses import dataclass

from fastapi import Depends, Header, HTTPException, Request

from .. import codes
from ..config import Settings
from ..notifier import Notifier
from ..privacy import Privacy
from ..ratelimit import RateLimiter, ip_key
from ..store import TOUCH_INTERVAL, ListRow, Store, TransferError
from .errors import list_not_found, rate_limited

MINUTE, HOUR = 60, 3600


@dataclass
class Context:
    """Per-app state, reachable from requests as request.app.state.ctx."""

    settings: Settings
    store: Store
    notifier: Notifier
    limiter: RateLimiter
    privacy: Privacy | None


def client_ip(request: Request) -> str:
    # Behind a proxy, uvicorn --proxy-headers puts the real client address
    # here (for proxies listed in FORWARDED_ALLOW_IPS). Never logged.
    return ip_key(request.client.host if request.client else "")


def get_ctx(request: Request) -> Context:
    return request.app.state.ctx


async def current_list(
    request: Request,
    ctx: Context = Depends(get_ctx),
    x_shoppinglist_list: str | None = Header(default=None),
) -> ListRow:
    """The list named by the X-ShoppingList-List header, or 404.

    Only misses (unknown/invalid codes) are rate-limited per IP: over the
    limit they get 429 instead of 404. A valid code always proceeds, so one
    client with a stale code cannot lock out everyone behind the same NAT.
    Guessing a 128-bit code is hopeless anyway; the limit caps the load.
    """
    norm = codes.normalize(x_shoppinglist_list or "")
    row = await ctx.store.find_list(codes.hash_code(norm)) if norm else None
    if row is None:
        retry = ctx.limiter.hit(
            "not_found", client_ip(request), ctx.settings.rate_not_found_per_minute, MINUTE
        )
        if retry is not None:
            raise rate_limited(retry)
        raise list_not_found()
    now = int(time.time())
    # The store throttles too; checking here saves a connection per request.
    if row.last_access_at < now - TOUCH_INTERVAL:
        await ctx.store.touch(row.id, now)
    return row


async def writable_list(
    row: ListRow = Depends(current_list), ctx: Context = Depends(get_ctx)
) -> ListRow:
    """current_list + the per-list write limit (POST/PATCH/DELETE)."""
    retry = ctx.limiter.hit("writes", str(row.id), ctx.settings.rate_writes_per_minute, MINUTE)
    if retry is not None:
        raise rate_limited(retry)
    return row


async def target_list(
    request: Request, ctx: Context = Depends(get_ctx),
    code: str | None = Header(default=None, alias="X-ShoppingList-Target-List"),
) -> ListRow:
    try:
        row = await current_list(request, ctx, code)
    except HTTPException as exc:
        if exc.status_code == 404:
            raise TransferError("transfer_target_not_found", 404) from exc
        raise
    return await writable_list(row, ctx)

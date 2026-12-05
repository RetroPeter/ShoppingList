"""ShoppingList sync server: app assembly (routing lives in ``api``, SQL in ``store``).

- Public multi-tenant service: anyone can create a list, the server
  generates its secret code; knowing the code = access to that list. The
  code travels only in the ``X-ShoppingList-List`` header, never in a URL
  the server could log. Share bundles: the token travels in
  ``X-ShoppingList-Bundle``, likewise never in a URL.
- REST for state and changes (single source of truth); ``/events`` = long
  polling: changes are visible on all open clients immediately, on app
  start every client fetches the full state via ``/list``.
- Everything lives under SHOPPINGLIST_API_PREFIX (default ``/``).
- Exactly ONE server process (one uvicorn worker): long-poll wake-ups,
  rate limits and cleanup are in-process state.
"""

import asyncio
import logging
import os
from contextlib import asynccontextmanager

from fastapi import FastAPI, Request

from . import cleanup, config, webclient
from .api import Context, register_handlers, router
from .config import MAX_IMAGE_BYTES, ConfigError, Settings
from .limits import BodyLimit
from .notifier import Notifier
from .privacy import Privacy
from .ratelimit import RateLimiter
from .store import Store
from .version import VERSION

# Buckets that refilled completely are dropped this often (memory only).
PRUNE_SECONDS = 60

log = logging.getLogger("shoppinglist")


async def _prune_loop(limiter: RateLimiter) -> None:
    while True:
        await asyncio.sleep(PRUNE_SECONDS)
        limiter.prune()


def create_app(settings: Settings | None = None) -> FastAPI:
    """Build the app; raises ConfigError for an invalid configuration.

    Without settings they are read from the environment. The database is
    opened in the lifespan (startup), not here.
    """
    if settings is None:
        settings = config.load(os.environ)
    privacy = Privacy.load(settings)
    ctx = Context(
        settings=settings,
        store=Store(settings.db_path, settings.images_dir),
        notifier=Notifier(),
        limiter=RateLimiter(),
        privacy=privacy,
    )

    @asynccontextmanager
    async def lifespan(_app: FastAPI):
        await ctx.store.init()
        tasks = [
            asyncio.create_task(cleanup.loop(ctx.store, ctx.notifier, settings)),
            asyncio.create_task(_prune_loop(ctx.limiter)),
        ]
        try:
            yield
        finally:
            for task in tasks:
                task.cancel()
            await asyncio.gather(*tasks, return_exceptions=True)

    # No /docs: Swagger UI would load scripts from a CDN.
    app = FastAPI(
        title="shoppinglist", version=VERSION, lifespan=lifespan,
        docs_url=None, redoc_url=None, openapi_url=None,
    )
    app.state.ctx = ctx

    register_handlers(app)

    @app.middleware("http")
    async def basic_security_headers(request: Request, call_next):
        # Also for API answers (JSON, photos): never sniffed into another type.
        response = await call_next(request)
        response.headers.setdefault("X-Content-Type-Options", "nosniff")
        response.headers.setdefault("Referrer-Policy", "no-referrer")
        return response

    app.add_middleware(BodyLimit, prefix=settings.api_prefix, upload_limit=MAX_IMAGE_BYTES)
    app.include_router(router, prefix=settings.api_prefix)
    webclient.install(app, settings.api_prefix)
    return app


def _setup_logging() -> None:
    # uvicorn configures only its own loggers; ours would print nothing.
    if not log.handlers:
        handler = logging.StreamHandler()
        handler.setFormatter(logging.Formatter("%(levelname)s:     %(message)s"))
        log.addHandler(handler)
        log.setLevel(logging.INFO)
        log.propagate = False


def __getattr__(name: str):
    """``app.main:app`` for uvicorn, created on first access.

    Lazy so that importing this module (tests, tools) does not read the
    environment; a configuration error stops the server with its message
    instead of a traceback.
    """
    if name != "app":
        raise AttributeError(name)
    _setup_logging()
    try:
        application = create_app()
    except ConfigError as e:
        raise SystemExit(f"shoppinglist: configuration error: {e}") from None
    globals()["app"] = application
    return application

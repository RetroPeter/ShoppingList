"""Same-origin web shell and public assets, alongside the existing API."""

import asyncio
from pathlib import Path
import re
from fastapi import FastAPI, HTTPException, Request
from fastapi.responses import FileResponse, HTMLResponse, RedirectResponse

WEB_DIR = Path(__file__).parent / "web"
CSP = (
    "default-src 'none'; script-src 'self'; style-src 'self' 'unsafe-inline'; "
    "connect-src 'self'; img-src 'self' blob: data:; manifest-src 'self'; "
    "worker-src 'self'; base-uri 'none'; form-action 'self'; frame-ancestors 'none'"
)
HEADERS = {
    "Content-Security-Policy": CSP,
    "Referrer-Policy": "no-referrer",
    "X-Content-Type-Options": "nosniff",
    "Cache-Control": "no-cache",
}


def install(app: FastAPI, prefix: str) -> None:
    @app.get(prefix + "/", include_in_schema=False)
    async def shell(request: Request):
        index = WEB_DIR / "index.html"
        if not index.is_file():
            return HTMLResponse(
                "<h1>ShoppingList</h1><p>Webclient nicht gebaut / Web client not built. Run npm ci and npm run build in web/.</p>",
                status_code=503,
                headers=HEADERS,
            )
        html = await asyncio.to_thread(index.read_text, encoding="utf-8")
        html = html.replace(
            "__SHOPPINGLIST_POLL_SECONDS__",
            str(request.app.state.ctx.settings.long_poll_seconds),
        )
        return HTMLResponse(html, headers=HEADERS)

    if prefix:

        @app.get(prefix, include_in_schema=False)
        async def slash():
            return RedirectResponse(prefix + "/", status_code=308)

    @app.get(prefix + "/{resource:path}", include_in_schema=False)
    async def resource(resource: str):
        # Registered AFTER API routes. Only actual public build files are served.
        path = (WEB_DIR / resource).resolve()
        if (
            not path.is_relative_to(WEB_DIR.resolve())
            or not path.is_file()
            or resource.startswith(".")
            or resource == "index.html"
        ):
            raise HTTPException(404)
        headers = dict(HEADERS)
        if re.search(r"/[^/]+-[\w-]{8,}\.", "/" + resource):
            headers["Cache-Control"] = "public, max-age=31536000, immutable"
        return FileResponse(path, headers=headers)

    @app.middleware("http")
    async def private_cache(request: Request, call_next):
        response = await call_next(request)
        relative = request.url.path.removeprefix(prefix).lstrip("/")
        if (
            request.headers.get("X-ShoppingList-List") is not None
            or request.headers.get("X-ShoppingList-Bundle") is not None
            or relative.split("/")[0]
            in {"lists", "list", "items", "photos", "images", "events", "bundle", "bundles"}
        ):
            response.headers["Cache-Control"] = "no-store"
        return response

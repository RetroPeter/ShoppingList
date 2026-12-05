"""Request size limit, applied before a body is read into memory.

Without it anybody who can reach the server (no code needed) could send a
multi-gigabyte JSON body and exhaust its memory: the body is parsed before
the list code is checked. Plain ASGI, so it also counts chunked uploads that
have no Content-Length header.
"""

from collections.abc import Awaitable, Callable
from typing import Any

from .config import MAX_IMAGE_BYTES

# Every JSON request is far below this (the largest, a transfer snapshot or
# 50 items of 200 characters, needs about 15 KB; the rest is headroom).
JSON_LIMIT = 128 * 1024
# Photo uploads: the image itself is capped again by the route.
SLACK = 64 * 1024

Scope = dict[str, Any]
Receive = Callable[[], Awaitable[dict[str, Any]]]
Send = Callable[[dict[str, Any]], Awaitable[None]]


class _TooLarge(Exception):
    pass


class BodyLimit:
    def __init__(self, app, prefix: str = "", upload_limit: int = MAX_IMAGE_BYTES) -> None:
        self.app = app
        self.prefix = prefix
        self.upload_limit = upload_limit + SLACK

    def limit_for(self, method: str, path: str) -> int:
        rest = path.removeprefix(self.prefix)
        is_upload = (method == "POST" and rest == "/photos") or (
            method == "PUT" and rest.startswith("/photos/") and rest.endswith("/thumb")
        )
        return self.upload_limit if is_upload else JSON_LIMIT

    async def __call__(self, scope: Scope, receive: Receive, send: Send) -> None:
        if scope["type"] != "http":
            await self.app(scope, receive, send)
            return
        limit = self.limit_for(scope.get("method", "GET"), scope.get("path", ""))
        declared = dict(scope.get("headers", [])).get(b"content-length")
        if declared is not None and declared.isdigit() and int(declared) > limit:
            await self._reject(send)
            return

        received = 0
        started = False

        async def counted_receive() -> dict[str, Any]:
            nonlocal received
            message = await receive()
            if message["type"] == "http.request":
                received += len(message.get("body", b""))
                if received > limit:
                    raise _TooLarge
            return message

        async def tracking_send(message: dict[str, Any]) -> None:
            nonlocal started
            if message["type"] == "http.response.start":
                started = True
            await send(message)

        try:
            await self.app(scope, counted_receive, tracking_send)
        except Exception as exc:
            # The framework's middleware may wrap the error in an ExceptionGroup.
            too_large = isinstance(exc, _TooLarge) or (
                isinstance(exc, BaseExceptionGroup) and exc.subgroup(_TooLarge) is not None
            )
            if not too_large:
                raise
            if not started:
                await self._reject(send)

    @staticmethod
    async def _reject(send: Send) -> None:
        body = b'{"detail":"request too large"}'
        await send({
            "type": "http.response.start",
            "status": 413,
            "headers": [
                (b"content-type", b"application/json"),
                (b"content-length", str(len(body)).encode()),
                (b"connection", b"close"),
            ],
        })
        await send({"type": "http.response.body", "body": body})

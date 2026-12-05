"""BodyLimit works on raw ASGI: no HTTP client needed."""

import pytest

from app.limits import JSON_LIMIT, SLACK, BodyLimit

pytestmark = pytest.mark.anyio

UPLOAD = 10 * 1024 * 1024


async def echo_app(scope, receive, send):
    """Reads the whole body like the framework does, then answers 200."""
    total = 0
    while True:
        message = await receive()
        total += len(message.get("body", b""))
        if not message.get("more_body"):
            break
    await send({"type": "http.response.start", "status": 200, "headers": []})
    await send({"type": "http.response.body", "body": str(total).encode()})


async def call(method, path, chunks, content_length=None, prefix=""):
    sent = []
    queue = list(chunks)

    async def receive():
        body = queue.pop(0) if queue else b""
        return {"type": "http.request", "body": body, "more_body": bool(queue)}

    async def send(message):
        sent.append(message)

    headers = [] if content_length is None else [(b"content-length", str(content_length).encode())]
    scope = {"type": "http", "method": method, "path": path, "headers": headers}
    await BodyLimit(echo_app, prefix=prefix, upload_limit=UPLOAD)(scope, receive, send)
    status = sent[0]["status"]
    return status, sent[1]["body"]


async def test_small_json_passes():
    assert await call("POST", "/items", [b"x" * 1000], content_length=1000) == (200, b"1000")


async def test_declared_oversize_is_rejected_without_reading():
    status, _ = await call("POST", "/lists", [b"x"], content_length=JSON_LIMIT + 1)
    assert status == 413


async def test_chunked_oversize_is_rejected():
    chunks = [b"x" * 16384] * 10  # 160 KiB, no Content-Length header
    status, body = await call("POST", "/items", chunks)
    assert status == 413 and b"too large" in body


async def test_photo_uploads_may_be_large_but_not_unbounded():
    assert (await call("POST", "/photos", [b"x" * 200_000], 200_000))[0] == 200
    assert (await call("PUT", "/photos/7/thumb", [b"x" * 200_000], 200_000))[0] == 200
    assert (await call("POST", "/photos", [b"x"], UPLOAD + SLACK + 1))[0] == 413
    # Only those two routes get the large limit.
    assert (await call("POST", "/items", [b"x"], 200_000))[0] == 413
    assert (await call("POST", "/items/3/photos", [b"x"], 200_000))[0] == 413


async def test_prefix_is_respected():
    assert (await call("POST", "/api/photos", [b"x"], 200_000, prefix="/api"))[0] == 200
    assert (await call("POST", "/api/items", [b"x"], 200_000, prefix="/api"))[0] == 413


async def test_non_http_scopes_pass_through():
    seen = []

    async def app(scope, receive, send):
        seen.append(scope["type"])

    await BodyLimit(app)({"type": "lifespan"}, None, None)
    assert seen == ["lifespan"]

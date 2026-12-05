"""Raw JPEG request bodies and writing them to disk."""

from pathlib import Path

from fastapi import HTTPException, Request


def write_file(path: Path, data: bytes) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_bytes(data)


async def read_jpeg(request: Request, limit: int) -> bytes:
    """Raw JPEG request body, at most ``limit`` bytes (413), JPEG
    signature (415). Raw body instead of multipart: keeps
    python-multipart out of the dependencies."""
    declared = request.headers.get("content-length")
    if declared and declared.isdigit() and int(declared) > limit:
        raise HTTPException(status_code=413, detail="image too large")
    # Streamed with a running total: a chunked upload has no length header.
    chunks, size = [], 0
    async for chunk in request.stream():
        size += len(chunk)
        if size > limit:
            raise HTTPException(status_code=413, detail="image too large")
        chunks.append(chunk)
    data = b"".join(chunks)
    if not data.startswith(b"\xff\xd8\xff"):
        raise HTTPException(status_code=415, detail="JPEG expected")
    return data

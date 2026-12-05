"""HTTP errors: the answers the routes raise and the mapping of store errors to answers."""

import math

from fastapi import FastAPI, HTTPException, Request
from fastapi.responses import JSONResponse

from ..store import (
    Conflict,
    EmptyText,
    LabelRequired,
    NotAPhoto,
    NotFound,
    PhotoLimit,
    TransferError,
)


def rate_limited(retry_after: float) -> HTTPException:
    return HTTPException(
        status_code=429,
        detail="rate_limited",
        headers={"Retry-After": str(max(1, math.ceil(retry_after)))},
    )


def bundle_not_found() -> HTTPException:
    return HTTPException(status_code=404, detail="bundle_not_found")


def list_not_found() -> HTTPException:
    return HTTPException(status_code=404, detail="list_not_found")


def label_required() -> HTTPException:
    return HTTPException(status_code=400, detail="text required to remember a photo")


def _answer(status: int, detail: str) -> JSONResponse:
    return JSONResponse({"detail": detail}, status_code=status)


def register_handlers(app: FastAPI) -> None:
    """Turn the errors of the store layer into their HTTP answers."""

    @app.exception_handler(NotFound)
    async def not_found(_request: Request, exc: NotFound):
        return _answer(404, exc.detail)

    @app.exception_handler(TransferError)
    async def transfer_error(_request: Request, exc: TransferError):
        return _answer(exc.status, str(exc))

    @app.exception_handler(Conflict)
    async def conflict(_request: Request, exc: Conflict):
        return _answer(409, exc.detail)

    @app.exception_handler(PhotoLimit)
    async def photo_limit(_request: Request, _exc: PhotoLimit):
        return _answer(409, "photo_limit")

    @app.exception_handler(EmptyText)
    async def empty_text(_request: Request, _exc: EmptyText):
        return _answer(400, "empty text")

    @app.exception_handler(LabelRequired)
    async def label_missing(_request: Request, _exc: LabelRequired):
        return _answer(400, label_required().detail)

    @app.exception_handler(NotAPhoto)
    async def not_a_photo(_request: Request, _exc: NotAPhoto):
        return _answer(400, "persist only applies to photo items")

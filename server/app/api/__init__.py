"""The HTTP API: one router per area, all under the API prefix."""

from fastapi import APIRouter

from . import bundles, items, lists, meta, photos
from .deps import Context
from .errors import register_handlers

router = APIRouter()
for module in (meta, lists, bundles, items, photos):
    router.include_router(module.router)

__all__ = ["Context", "register_handlers", "router"]

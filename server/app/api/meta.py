"""Service information: health, server info, word list, privacy notice."""

from fastapi import APIRouter, Depends, HTTPException, Request, Response

from .. import landing
from ..emojis import WORDS, WORDS_HASH
from ..version import VERSION
from .deps import Context, get_ctx

router = APIRouter()


@router.get("/healthz")
async def healthz():
    return {"ok": True}


@router.get("/info")
async def info(ctx: Context = Depends(get_ctx)):
    return {
        "version": VERSION,
        "api_url": ctx.settings.api_url,
        "share_url": ctx.settings.share_url,
        "privacy": {"hash": ctx.privacy.hash} if ctx.privacy else None,
        "words_hash": WORDS_HASH,
    }


@router.get("/words")
async def words():
    return {"hash": WORDS_HASH, "words": WORDS}


@router.get("/privacy")
async def privacy_text(request: Request, lang: str | None = None, ctx: Context = Depends(get_ctx)):
    if ctx.privacy is None:
        raise HTTPException(status_code=404, detail="privacy notice disabled")
    if lang not in landing.LANGS:
        lang = landing.pick_lang(request.headers.get("accept-language"))
    return Response(
        ctx.privacy.text(lang),
        media_type="text/markdown; charset=utf-8",
        headers={"Vary": "Accept-Language"},
    )

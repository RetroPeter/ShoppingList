"""Normalizing and checking the texts clients send."""

import re

from fastapi import HTTPException

from ..emojis import resolve

MAX_ITEMS_PER_REQUEST = 50
MAX_TEXT_LENGTH = 200
MAX_AUTHOR_LENGTH = 40
MAX_NAME_LENGTH = 60


def normalize(raw: str) -> str:
    return re.sub(r"\s+", " ", raw).strip()


def normalize_author(raw: str | None) -> str | None:
    return normalize(raw or "")[:MAX_AUTHOR_LENGTH] or None


def split_bulk(raw: str) -> list[str]:
    """Split bulk input on commas, semicolons and newlines (max 50 items)."""
    parts = re.split(r"[,;\n]+", raw)
    cleaned = [normalize(p) for p in parts]
    return [p for p in cleaned if p][:MAX_ITEMS_PER_REQUEST]


def check_length(text: str) -> None:
    if len(text) > MAX_TEXT_LENGTH:
        raise HTTPException(
            status_code=400, detail=f"text too long (max {MAX_TEXT_LENGTH} characters)"
        )


def resolve_text(raw: str) -> tuple[str, str | None]:
    """(text, emoji) of a caption or item text; blank stays ("", None)."""
    return resolve(normalize(raw)) if raw.strip() else ("", None)


def list_name(raw: str) -> str:
    name = normalize(raw)
    if not 1 <= len(name) <= MAX_NAME_LENGTH:
        raise HTTPException(
            status_code=400, detail=f"name must be 1-{MAX_NAME_LENGTH} characters"
        )
    return name

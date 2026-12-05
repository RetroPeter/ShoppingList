"""Row shapes, SQL fragments and small pure helpers shared by the store modules."""

import re
from dataclasses import dataclass

DAY = 86400
# last_access_at is written at most once per hour and list: a long-polling
# client would otherwise cause a write every few seconds.
TOUCH_INTERVAL = 3600
# Undo window of a transfer; also keeps the original photo alive that long.
TRANSFER_TTL = 3600
# Server-generated names only - never a client-supplied path.
IMAGE_NAME_RE = re.compile(r"^[0-9a-f]{32}\.jpg$")
THUMB_SUFFIX = ".thumb.jpg"

# Items joined with their photo (LEFT JOIN: text items have none).
ITEM_SELECT = (
    "SELECT i.id, i.text, i.emoji, i.created_at, i.author, i.done,"
    " p.id, p.name, p.has_thumb"
    " FROM items i LEFT JOIN photos p ON p.id = i.photo_id"
)
PHOTO_COLUMNS = "id, name, label, has_thumb, created_at"
# A photo nothing refers to any more: not remembered, no item uses it.
UNUSED = (
    "persistent = 0 AND NOT EXISTS (SELECT 1 FROM items WHERE items.photo_id = photos.id)"
)


@dataclass(frozen=True)
class ListRow:
    id: int
    name: str
    revision: int
    created_at: int
    last_access_at: int


def item_json(row: tuple) -> dict:
    """Item JSON from an ITEM_SELECT row."""
    return {
        "id": row[0],
        "text": row[1],
        "emoji": row[2],
        "created_at": row[3],
        "author": row[4],
        "done": bool(row[5]),
        "photo": None if row[6] is None
        else {"id": row[6], "name": row[7], "thumb": bool(row[8])},
    }


def photo_json(row: tuple) -> dict:
    """Library photo JSON from a PHOTO_COLUMNS row."""
    return {
        "id": row[0],
        "name": row[1],
        "label": row[2],
        "thumb": bool(row[3]),
        "created_at": row[4],
    }


def display_label(text: str, emoji: str | None) -> str:
    """Label of a remembered photo: the item text with its emoji in front.

    Resolving the label again (reuse, rename) gives the same text and
    emoji back - a typed emoji wins, an automatic one comes out the same.
    """
    return f"{emoji} {text}" if emoji else text


def text_key(text: str) -> str:
    """Duplicate-check key of an item text (full Unicode case folding)."""
    return text.casefold()


def check_image_name(name: str) -> None:
    if not isinstance(name, str) or not IMAGE_NAME_RE.match(name):
        raise ValueError(f"invalid image name: {name!r}")

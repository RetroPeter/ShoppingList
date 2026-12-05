"""Photos: items with a picture, thumbnails, the remembered library, orphan cleanup."""

import asyncio
import logging
from collections.abc import Callable, Iterable

from .base import StoreBase
from .errors import LabelRequired, PhotoNotFound, ThumbExists
from .rows import IMAGE_NAME_RE, PHOTO_COLUMNS, UNUSED, check_image_name, display_label, photo_json, text_key

log = logging.getLogger("shoppinglist")


class PhotosMixin(StoreBase):
    async def add_photo(
        self,
        list_id: int,
        caption: str,
        emoji: str | None,
        author: str | None,
        name: str,
        now: int,
        persist: bool = False,
        max_persistent: int = 0,
    ) -> tuple[dict, int, bool]:
        """Photo + its item, for a file the caller has already written to
        ``image_path(list_id, name)``; on any error the caller calls
        ``drop_uncommitted_files``.

        persist: remember the photo with label = emoji + caption (LabelRequired
        without one). Over max_persistent the item is still created, just
        not remembered. Returns (item, revision, limit_reached).
        """
        check_image_name(name)
        if persist and not caption:
            raise LabelRequired()
        async with self.write(list_id) as conn:
            limit_reached = persist and not await self._below_limit(conn, list_id, max_persistent)
            remember = persist and not limit_reached
            cur = await conn.execute(
                "INSERT INTO photos(list_id, name, label, persistent, created_at) "
                "VALUES (?, ?, ?, ?, ?) RETURNING id",
                (list_id, name, display_label(caption, emoji) if remember else None,
                 1 if remember else 0, now),
            )
            photo_id = (await cur.fetchone())[0]
            item_id = await self._insert_photo_item(
                conn, list_id, photo_id, caption, emoji, author, now
            )
            item = await self._fetch_item(conn, item_id)
            revision = await self._bump(conn, list_id)
        return item, revision, limit_reached

    async def add_photo_item(
        self,
        list_id: int,
        photo_id: int,
        text_emoji: tuple[str, str | None] | None,
        author: str | None,
        now: int,
        resolve: Callable[[str], tuple[str, str | None]],
    ) -> tuple[dict, int]:
        """One more item with an existing photo of this list (suggestion,
        undo): (item, revision). Without text_emoji text and emoji come
        from ``resolve(label)`` (or "" without a label). Clears orphaned_at; NotFound
        ("photo") once the photo is gone."""
        async with self.write(list_id) as conn:
            cur = await conn.execute(
                "UPDATE photos SET orphaned_at=NULL WHERE id=? AND list_id=? RETURNING label",
                (photo_id, list_id),
            )
            row = await cur.fetchone()
            if row is None:
                raise PhotoNotFound()
            if text_emoji is None:
                text_emoji = resolve(row[0]) if row[0] else ("", None)
            text, emoji = text_emoji
            item_id = await self._insert_photo_item(conn, list_id, photo_id, text, emoji, author, now)
            item = await self._fetch_item(conn, item_id)
            revision = await self._bump(conn, list_id)
        return item, revision

    async def set_thumb(
        self, list_id: int, photo_id: int, place: Callable[[str], None] | None = None
    ) -> tuple[str, int]:
        """Record the thumbnail of a photo of this list: (name, revision).

        ``place(name)`` (blocking, run in a thread) moves the file into
        place inside the transaction: if it fails, nothing is recorded, and
        the cleanup cannot delete the photo in between. PhotoNotFound
        for unknown or orphaned photos, ThumbExists when it already
        has one.
        """
        async with self.write(list_id) as conn:
            cur = await conn.execute(
                "SELECT name, has_thumb FROM photos "
                "WHERE id=? AND list_id=? AND orphaned_at IS NULL",
                (photo_id, list_id),
            )
            row = await cur.fetchone()
            if row is None:
                raise PhotoNotFound()
            if row[1]:
                raise ThumbExists()
            await conn.execute("UPDATE photos SET has_thumb=1 WHERE id=?", (photo_id,))
            revision = await self._bump(conn, list_id)
            if place is not None:
                await asyncio.to_thread(place, row[0])
            return row[0], revision

    async def photo_file(self, list_id: int, name: str) -> bool | None:
        """has_thumb of the photo with this name in this list, or None."""
        if not isinstance(name, str) or not IMAGE_NAME_RE.match(name):
            return None
        async with self._connect() as conn:
            cur = await conn.execute(
                "SELECT has_thumb FROM photos WHERE list_id=? AND name=?", (list_id, name)
            )
            row = await cur.fetchone()
        return None if row is None else bool(row[0])

    async def rename_photo(
        self, list_id: int, photo_id: int, text: str, emoji: str | None
    ) -> tuple[dict, int]:
        """Rename a remembered photo to the resolved (text, emoji): label =
        emoji + text, every item with this photo gets text and emoji:
        (photo, revision). PhotoNotFound unless remembered."""
        async with self.write(list_id) as conn:
            cur = await conn.execute(
                f"UPDATE photos SET label=? WHERE id=? AND list_id=? AND persistent=1 "
                f"RETURNING {PHOTO_COLUMNS}",
                (display_label(text, emoji), photo_id, list_id),
            )
            row = await cur.fetchone()
            if row is None:
                raise PhotoNotFound()
            # Photo items are outside the unique index: no conflicts here.
            await conn.execute(
                "UPDATE items SET text=?, text_key=?, emoji=? WHERE list_id=? AND photo_id=?",
                (text, text_key(text), emoji, list_id, photo_id),
            )
            return photo_json(row), await self._bump(conn, list_id)

    async def forget_photo(self, list_id: int, photo_id: int, now: int) -> int:
        """Remove a remembered photo from the library (orphaned when no
        item uses it): revision. PhotoNotFound unless remembered."""
        async with self.write(list_id) as conn:
            cur = await conn.execute(
                "UPDATE photos SET persistent=0, label=NULL "
                "WHERE id=? AND list_id=? AND persistent=1 RETURNING id",
                (photo_id, list_id),
            )
            if await cur.fetchone() is None:
                raise PhotoNotFound()
            await self._orphan_unused(conn, [photo_id], now)
            return await self._bump(conn, list_id)

    async def delete_orphaned_photos(self, before: int) -> list[tuple[int, str]]:
        """Delete photos orphaned before ``before``: [(list_id, name)].

        Re-checks "unused" in the same statement, so a photo an undo just
        took back is never removed. Orphaned photos appear nowhere in
        GET /list, hence no revision bump. The caller removes the files
        (``remove_photo_files``).
        """
        async with self.write() as conn:
            cur = await conn.execute(
                f"DELETE FROM photos WHERE orphaned_at < ? AND {UNUSED} RETURNING list_id, name",
                (before,),
            )
            rows = await cur.fetchall()
        return sorted((r[0], r[1]) for r in rows)

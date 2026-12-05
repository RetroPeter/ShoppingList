"""Text items: add, edit, reorder, check off, delete."""

import sqlite3

from .base import StoreBase
from .errors import Conflict, EmptyText, LabelRequired, NotAPhoto, NotFound, PhotoLimit
from .rows import display_label, text_key


class ItemsMixin(StoreBase):
    async def add_items(
        self,
        list_id: int,
        resolved: list[tuple[str, str | None]],
        author: str | None,
        now: int,
    ) -> tuple[list[dict], int, int]:
        """Add text items: (created, skipped, revision).

        ``resolved`` = (text, emoji) pairs, already normalized. Duplicates
        (case-insensitive) of open items are skipped and counted. A
        duplicate of a checked-off item brings that item back (done=0, new
        author/emoji/created_at, same place in the order) and counts as
        created; new items go to the end.
        """
        if not resolved:
            raise EmptyText()
        created: list[dict] = []
        skipped = 0
        async with self.write(list_id) as conn:
            for text, emoji in resolved:
                cur = await conn.execute(
                    "UPDATE items SET done=0, author=?, created_at=?, emoji=? "
                    "WHERE list_id=? AND text_key=? AND done=1 AND photo_id IS NULL "
                    "RETURNING id",
                    (author, now, emoji, list_id, text_key(text)),
                )
                row = await cur.fetchone()
                if row is None:
                    # The unique index decides; a conflict = open duplicate.
                    cur = await conn.execute(
                        "INSERT INTO items(list_id, text, text_key, emoji, created_at, author, position) "
                        "VALUES (?, ?, ?, ?, ?, ?, ?) ON CONFLICT DO NOTHING RETURNING id",
                        (list_id, text, text_key(text), emoji, now, author,
                         await self._end_position(conn, list_id)),
                    )
                    row = await cur.fetchone()
                if row is None:
                    skipped += 1
                else:
                    # Full row: clients deserialize "created" into the same
                    # item type as GET /list and need id and created_at.
                    created.append(await self._fetch_item(conn, row[0]))
            if created:
                revision = await self._bump(conn, list_id)
            else:
                revision = await self._current(conn, list_id)
        return created, skipped, revision

    async def update_item(
        self,
        list_id: int,
        item_id: int,
        text_emoji: tuple[str, str | None] | None,
        done: bool | None,
        persist: bool | None = None,
        max_persistent: int = 0,
    ) -> dict:
        """Change text/emoji, done and/or the remember flag of the item's photo.

        persist=True remembers the photo with label = the item's emoji +
        text after this change (an already remembered photo keeps its label);
        persist=False removes it from the library. Raises NotFound (not in
        this list), EmptyText (text item without text; photo items may drop
        their caption), Conflict (the text already exists in the list),
        NotAPhoto, LabelRequired, PhotoLimit, ValueError (nothing to change).
        Nothing is changed when it raises.
        """
        if text_emoji is None and done is None and persist is None:
            raise ValueError("nothing to change")
        try:
            async with self.write(list_id) as conn:
                cur = await conn.execute(
                    "SELECT i.text, i.emoji, i.photo_id, p.persistent FROM items i "
                    "LEFT JOIN photos p ON p.id = i.photo_id WHERE i.id=? AND i.list_id=?",
                    (item_id, list_id),
                )
                existing = await cur.fetchone()
                if existing is None:
                    raise NotFound()
                text, emoji, photo_id, persistent = existing
                if persist is not None and photo_id is None:
                    raise NotAPhoto()
                sets: list[str] = []
                params: list = []
                if text_emoji is not None:
                    text, emoji = text_emoji
                    if not text and photo_id is None:
                        raise EmptyText()
                    sets += ["text=?", "text_key=?", "emoji=?"]
                    params += [text, text_key(text), emoji]
                if done is not None:
                    sets.append("done=?")
                    params.append(1 if done else 0)
                if persist and not persistent:
                    if not text:
                        raise LabelRequired()
                    if not await self._below_limit(conn, list_id, max_persistent):
                        raise PhotoLimit()
                    await conn.execute(
                        "UPDATE photos SET persistent=1, label=?, orphaned_at=NULL WHERE id=?",
                        (display_label(text, emoji), photo_id),
                    )
                elif persist is False and persistent:
                    await conn.execute(
                        "UPDATE photos SET persistent=0, label=NULL WHERE id=?", (photo_id,)
                    )
                if sets:
                    await conn.execute(
                        f"UPDATE items SET {', '.join(sets)} WHERE id=? AND list_id=?",
                        (*params, item_id, list_id),
                    )
                item = await self._fetch_item(conn, item_id)
                await self._bump(conn, list_id)
        except sqlite3.IntegrityError:
            raise Conflict() from None
        return item

    async def move_item(self, list_id: int, item_id: int, after_id: int | None) -> int:
        """Put an item right after ``after_id`` (None = first): revision.

        Renumbers the whole list in one transaction - lists are short, and
        a concurrent move simply wins or loses as a whole.
        """
        async with self.write(list_id) as conn:
            cur = await conn.execute(
                "SELECT id FROM items WHERE list_id=? ORDER BY position, id", (list_id,)
            )
            ids = [r[0] for r in await cur.fetchall()]
            if item_id not in ids or (after_id is not None and after_id not in ids):
                raise NotFound()
            ids.remove(item_id)
            ids.insert(0 if after_id is None else ids.index(after_id) + 1, item_id)
            await conn.executemany(
                "UPDATE items SET position=? WHERE id=?", [(i, item) for i, item in enumerate(ids)]
            )
            return await self._bump(conn, list_id)

    async def delete_item(self, list_id: int, item_id: int, now: int) -> int:
        """Delete an item (its photo is orphaned if nothing else uses it):
        revision."""
        async with self.write(list_id) as conn:
            cur = await conn.execute(
                "DELETE FROM items WHERE id=? AND list_id=? RETURNING photo_id",
                (item_id, list_id),
            )
            row = await cur.fetchone()
            if row is None:
                raise NotFound()
            await self._orphan_unused(conn, [row[0]], now)
            return await self._bump(conn, list_id)

    async def delete_done(self, list_id: int, now: int) -> tuple[int, int]:
        """Remove all checked-off items: (removed, revision)."""
        async with self.write(list_id) as conn:
            cur = await conn.execute(
                "DELETE FROM items WHERE list_id=? AND done=1 RETURNING photo_id", (list_id,)
            )
            rows = await cur.fetchall()
            if rows:
                await self._orphan_unused(conn, [r[0] for r in rows], now)
                revision = await self._bump(conn, list_id)
            else:
                revision = await self._current(conn, list_id)
        return len(rows), revision

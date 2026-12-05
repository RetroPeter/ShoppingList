"""Lists: create, find, rename, expire and delete."""

import sqlite3

from .base import StoreBase
from .errors import ListExists, ListNotFound
from .rows import DAY, ITEM_SELECT, PHOTO_COLUMNS, TOUCH_INTERVAL, TRANSFER_TTL, ListRow, item_json, photo_json


class ListsMixin(StoreBase):
    async def create_list(self, key_hash: str, name: str, now: int) -> int:
        try:
            async with self.write() as conn:
                cur = await conn.execute(
                    "INSERT INTO lists(key_hash, name, revision, created_at, last_access_at) "
                    "VALUES (?, ?, 0, ?, ?) RETURNING id",
                    (key_hash, name, now, now),
                )
                return (await cur.fetchone())[0]
        except sqlite3.IntegrityError:
            raise ListExists() from None

    async def find_list(self, key_hash: str) -> ListRow | None:
        async with self._connect() as conn:
            cur = await conn.execute(
                "SELECT id, name, revision, created_at, last_access_at "
                "FROM lists WHERE key_hash=?",
                (key_hash,),
            )
            row = await cur.fetchone()
        return ListRow(*row) if row else None

    async def list_names(self, key_hashes: list[str]) -> dict[str, str]:
        """key_hash -> name of the lists that exist (others are left out)."""
        if not key_hashes:
            return {}
        marks = ",".join("?" * len(key_hashes))
        async with self._connect() as conn:
            cur = await conn.execute(
                f"SELECT key_hash, name FROM lists WHERE key_hash IN ({marks})", key_hashes
            )
            return {r[0]: r[1] for r in await cur.fetchall()}

    async def touch(self, list_id: int, now: int) -> None:
        """Record an access, at most once per TOUCH_INTERVAL (no revision bump)."""
        async with self._connect() as conn:
            # Single statement in autocommit mode = its own transaction.
            await conn.execute(
                "UPDATE lists SET last_access_at=? WHERE id=? AND last_access_at < ?",
                (now, list_id, now - TOUCH_INTERVAL),
            )

    async def get_list(self, list_id: int) -> tuple[str, list[dict], list[dict], int]:
        """(name, items, remembered photos newest first, revision) from one
        snapshot."""
        async with self._read() as conn:
            cur = await conn.execute("SELECT name, revision FROM lists WHERE id=?", (list_id,))
            row = await cur.fetchone()
            if row is None:
                raise ListNotFound()
            cur = await conn.execute(f"{ITEM_SELECT} WHERE i.list_id=? ORDER BY i.position, i.id", (list_id,))
            items = [item_json(r) for r in await cur.fetchall()]
            cur = await conn.execute(
                f"SELECT {PHOTO_COLUMNS} FROM photos WHERE list_id=? AND persistent=1 "
                "ORDER BY created_at DESC, id DESC",
                (list_id,),
            )
            photos = [photo_json(r) for r in await cur.fetchall()]
        return row[0], items, photos, row[1]

    async def rename(self, list_id: int, name: str) -> int:
        async with self.write(list_id) as conn:
            cur = await conn.execute(
                "UPDATE lists SET name=?, revision = revision + 1 WHERE id=? RETURNING revision",
                (name, list_id),
            )
            return (await cur.fetchone())[0]

    async def revision(self, list_id: int) -> int | None:
        async with self._connect() as conn:
            cur = await conn.execute("SELECT revision FROM lists WHERE id=?", (list_id,))
            row = await cur.fetchone()
        return row[0] if row else None

    async def delete_expired(self, now: int, empty_days: int, idle_days: int) -> list[int]:
        """Delete lists for inactivity (0 disables a rule); returns their ids.

        Without items (done items count as items): last access older than
        empty_days. With items: older than idle_days. The DELETE applies the
        rules itself in one transaction, so a list accessed a moment ago is
        never removed. Expired share bundles go in the same transaction.
        Items and photos go via cascade; the caller removes the image
        directories afterwards (``remove_list_dirs``) and wakes waiters.
        """
        has_items = "EXISTS (SELECT 1 FROM items WHERE items.list_id = lists.id)"
        rules: list[str] = []
        params: list[int] = []
        if empty_days > 0:
            rules.append(f"(last_access_at < ? AND NOT {has_items})")
            params.append(now - empty_days * DAY)
        if idle_days > 0:
            rules.append(f"(last_access_at < ? AND {has_items})")
            params.append(now - idle_days * DAY)
        async with self.write() as conn:
            await conn.execute("DELETE FROM item_transfers WHERE created_at<=?", (now - TRANSFER_TTL,))
            await conn.execute("DELETE FROM bundles WHERE expires_at<=?", (now,))
            if not rules:
                return []
            cur = await conn.execute(
                f"DELETE FROM lists WHERE {' OR '.join(rules)} RETURNING id", params
            )
            ids = [r[0] for r in await cur.fetchall()]
        return sorted(ids)

    async def delete_list(self, list_id: int) -> bool:
        """Delete a list with everything in it (items, photos, transfers go
        via cascade); False if it was already gone. The caller removes the
        image directory afterwards (``remove_list_dirs``) and wakes waiters."""
        async with self.write() as conn:
            cur = await conn.execute("DELETE FROM lists WHERE id=? RETURNING id", (list_id,))
            return await cur.fetchone() is not None

"""Connections, transactions and the SQL helpers every store module needs."""

import asyncio
import logging
from collections.abc import AsyncIterator, Callable, Iterable
from contextlib import asynccontextmanager
from datetime import datetime, timezone
from pathlib import Path

import aiosqlite

from .errors import ListNotFound
from .files import FileStore
from .rows import ITEM_SELECT, TRANSFER_TTL, UNUSED, item_json, text_key

log = logging.getLogger("shoppinglist")


class StoreBase(FileStore):
    def __init__(self, db_path: str | Path, images_dir: str | Path) -> None:
        self.db_path = Path(db_path)
        self.images_dir = Path(images_dir)
        # Timestamp of migration backups; tests pin it.
        self.clock: Callable[[], datetime] = lambda: datetime.now(timezone.utc)

    # --- connections and transactions --------------------------------------

    @asynccontextmanager
    async def _connect(self) -> AsyncIterator[aiosqlite.Connection]:
        """One connection per operation."""
        # isolation_level=None: the sqlite3 module opens no implicit
        # transaction, the explicit BEGIN / BEGIN IMMEDIATE are the only ones.
        async with aiosqlite.connect(self.db_path, isolation_level=None) as conn:
            await conn.execute("PRAGMA busy_timeout=5000")
            # Per connection in SQLite; needed for ON DELETE CASCADE.
            await conn.execute("PRAGMA foreign_keys=ON")
            yield conn

    @asynccontextmanager
    async def write(self, list_id: int | None = None) -> AsyncIterator[aiosqlite.Connection]:
        """Write transaction, committed on success, rolled back on error.

        SQLite: BEGIN IMMEDIATE takes the write lock up front. With a
        list_id the list must exist (else ListNotFound) - on PostgreSQL this is
        where ``SELECT ... FROM lists WHERE id=? FOR UPDATE`` goes.
        """
        async with self._connect() as conn:
            await conn.execute("BEGIN IMMEDIATE")
            try:
                if list_id is not None:
                    cur = await conn.execute("SELECT id FROM lists WHERE id=?", (list_id,))
                    if await cur.fetchone() is None:
                        raise ListNotFound()
                yield conn
                await conn.commit()
            except BaseException:
                await conn.rollback()
                raise

    @asynccontextmanager
    async def _read(self) -> AsyncIterator[aiosqlite.Connection]:
        """Read transaction: all statements see one snapshot."""
        async with self._connect() as conn:
            await conn.execute("BEGIN")
            try:
                yield conn
            finally:
                await conn.rollback()

    @staticmethod
    async def _bump(conn: aiosqlite.Connection, list_id: int) -> int:
        cur = await conn.execute(
            "UPDATE lists SET revision = revision + 1 WHERE id = ? RETURNING revision",
            (list_id,),
        )
        return (await cur.fetchone())[0]

    @staticmethod
    async def _current(conn: aiosqlite.Connection, list_id: int) -> int:
        cur = await conn.execute("SELECT revision FROM lists WHERE id=?", (list_id,))
        return (await cur.fetchone())[0]

    # --- SQL helpers shared by items, photos and transfers -------------------

    @staticmethod
    async def _fetch_item(conn: aiosqlite.Connection, item_id: int) -> dict:
        cur = await conn.execute(f"{ITEM_SELECT} WHERE i.id=?", (item_id,))
        return item_json(await cur.fetchone())

    @staticmethod
    async def _end_position(conn: aiosqlite.Connection, list_id: int) -> int:
        cur = await conn.execute(
            "SELECT COALESCE(MAX(position) + 1, 0) FROM items WHERE list_id=?", (list_id,)
        )
        return (await cur.fetchone())[0]

    @staticmethod
    async def _below_limit(conn: aiosqlite.Connection, list_id: int, max_persistent: int) -> bool:
        """Room for one more remembered photo (0 = no limit)."""
        if max_persistent <= 0:
            return True
        cur = await conn.execute(
            "SELECT COUNT(*) FROM photos WHERE list_id=? AND persistent=1", (list_id,)
        )
        return (await cur.fetchone())[0] < max_persistent

    @staticmethod
    async def _orphan_unused(
        conn: aiosqlite.Connection, photo_ids: Iterable[int | None], now: int
    ) -> None:
        """Mark photos orphaned that are neither remembered nor used."""
        for photo_id in {p for p in photo_ids if p is not None}:
            # Photos can become unused later, after forgetting or deleting
            # another item. Protect every still-undoable original.
            cur = await conn.execute(
                "SELECT MAX(created_at) FROM item_transfers WHERE original_photo_id=? AND undone=0",
                (photo_id,),
            )
            latest = (await cur.fetchone())[0]
            protected_until = max(now, latest + TRANSFER_TTL) if latest is not None else now
            await conn.execute(
                f"UPDATE photos SET orphaned_at=? WHERE id=? AND orphaned_at IS NULL AND {UNUSED}",
                (protected_until, photo_id),
            )

    @staticmethod
    async def _insert_photo_item(
        conn: aiosqlite.Connection, list_id: int, photo_id: int,
        text: str, emoji: str | None, author: str | None, now: int,
    ) -> int:
        cur = await conn.execute(
            "INSERT INTO items(list_id, text, text_key, emoji, created_at, author, photo_id, position) "
            "VALUES (?, ?, ?, ?, ?, ?, ?, ?) RETURNING id",
            (list_id, text, text_key(text), emoji, now, author, photo_id,
             await StoreBase._end_position(conn, list_id)),
        )
        return (await cur.fetchone())[0]

    async def drop_uncommitted_files(self, files: Iterable[tuple[int, str]]) -> None:
        """Remove files written for an operation that failed or was cancelled.

        A commit may succeed just before cancellation is reported, so a file
        whose photo row exists is kept. If the database cannot be read,
        keeping an extra file is safer than losing a photo.
        """
        for list_id, name in files:
            try:
                async with self._read() as conn:
                    cur = await conn.execute(
                        "SELECT id FROM photos WHERE list_id=? AND name=?", (list_id, name)
                    )
                    retained = await cur.fetchone() is not None
                if not retained:
                    await asyncio.to_thread(self.remove_photo_files, [(list_id, name)])
            except Exception:
                log.warning("file cleanup after a failed write deferred")

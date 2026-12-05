"""Schema migrations, the start-up check and the backup before a migration."""

import logging
import os
import sqlite3
from datetime import timezone
from pathlib import Path

from .base import StoreBase

log = logging.getLogger("shoppinglist")

# Ordered migrations; schema_version.version = number of scripts applied.
# Never edit an applied script - append a new one. Each script is a tuple of
# single statements (no executescript: it commits on its own).
#
# Ids are never reused (AUTOINCREMENT): a recycled list id would inherit
# rate-limit buckets, long-poll waiters and the image directory of a
# deleted list, a recycled item id could let a stale client change another
# item. PostgreSQL equivalent: id BIGINT GENERATED ALWAYS AS IDENTITY
# (sequences never hand out a value twice).
MIGRATIONS: list[tuple[str, ...]] = [
    (
        "CREATE TABLE lists ("
        " id             INTEGER PRIMARY KEY AUTOINCREMENT,"
        " key_hash       TEXT    NOT NULL UNIQUE,"
        " name           TEXT    NOT NULL,"
        " revision       BIGINT  NOT NULL DEFAULT 0,"
        " created_at     BIGINT  NOT NULL,"
        " last_access_at BIGINT  NOT NULL)",
        # name: <32 hex>.jpg, thumbnail file <32 hex>.thumb.jpg. label is
        # set while the photo is remembered (persistent=1).
        "CREATE TABLE photos ("
        " id          INTEGER PRIMARY KEY AUTOINCREMENT,"
        " list_id     BIGINT  NOT NULL REFERENCES lists(id) ON DELETE CASCADE,"
        " name        TEXT    NOT NULL,"
        " has_thumb   INTEGER NOT NULL DEFAULT 0,"
        " label       TEXT,"
        " persistent  INTEGER NOT NULL DEFAULT 0,"
        " created_at  BIGINT  NOT NULL,"
        " orphaned_at BIGINT)",
        "CREATE INDEX photos_list ON photos(list_id)",
        "CREATE INDEX photos_orphaned ON photos(orphaned_at)",
        "CREATE TABLE items ("
        " id         INTEGER PRIMARY KEY AUTOINCREMENT,"
        " list_id    BIGINT  NOT NULL REFERENCES lists(id) ON DELETE CASCADE,"
        " text       TEXT    NOT NULL,"
        " text_key   TEXT    NOT NULL,"
        " emoji      TEXT,"
        " created_at BIGINT  NOT NULL,"
        " author     TEXT,"
        " done       INTEGER NOT NULL DEFAULT 0,"
        " photo_id   BIGINT  REFERENCES photos(id),"
        # Shared order of the list (0, 1, 2 ...): new items go to the end,
        # a move renumbers the list.
        " position   BIGINT  NOT NULL)",
        "CREATE INDEX items_list ON items(list_id, position)",
        "CREATE INDEX items_photo ON items(photo_id)",
        # Photo items may share a caption (or have none), so uniqueness only
        # applies to text items. The index is what enforces it - a
        # read-then-insert check would race between concurrent clients.
        "CREATE UNIQUE INDEX items_text_unique ON items(list_id, text_key)"
        " WHERE photo_id IS NULL",
        "CREATE INDEX lists_access ON lists(last_access_at)",
    ),
    (
        "CREATE TABLE item_transfers ("
        " operation_id TEXT PRIMARY KEY,"
        " source_id BIGINT NOT NULL REFERENCES lists(id) ON DELETE CASCADE,"
        " target_id BIGINT NOT NULL REFERENCES lists(id) ON DELETE CASCADE,"
        " item_id BIGINT NOT NULL, request_json TEXT NOT NULL, original_json TEXT NOT NULL,"
        " result_json TEXT NOT NULL, photo_state_json TEXT NOT NULL, original_photo_id BIGINT,"
        " created_at BIGINT NOT NULL, undone INTEGER NOT NULL DEFAULT 0)",
        "CREATE INDEX item_transfers_created ON item_transfers(created_at)",
    ),
    (
        # Share bundles: token_hash = lookup key, payload = codes encrypted
        # with the token (see bundles.py). No reference to lists: the server
        # knows a bundle's lists only while a request carries its token.
        "CREATE TABLE bundles ("
        " id         INTEGER PRIMARY KEY AUTOINCREMENT,"
        " token_hash TEXT    NOT NULL UNIQUE,"
        " payload    BLOB    NOT NULL,"
        " created_at BIGINT  NOT NULL,"
        " expires_at BIGINT  NOT NULL)",
        "CREATE INDEX bundles_expires ON bundles(expires_at)",
    ),
]


class SchemaMixin(StoreBase):
    async def _schema_version(self) -> int:
        """Applied migrations; 0 for a new database."""
        async with self._connect() as conn:
            try:
                cur = await conn.execute("SELECT version FROM schema_version")
            except sqlite3.OperationalError as e:
                if "no such table" in str(e):
                    return 0
                raise
            row = await cur.fetchone()
        return row[0] if row else 0

    async def backup(self, version: int) -> Path:
        """Consistent copy of the database next to it, named after the
        schema version it holds. Never overwrites a file.

        SQLite: VACUUM INTO (WAL-safe snapshot, outside any transaction).
        A PostgreSQL backend runs pg_dump here instead.
        """
        stamp = self.clock().astimezone(timezone.utc).strftime("%Y%m%dT%H%M%SZ")
        target = self.db_path.with_name(f"{self.db_path.stem}.schema{version}-{stamp}.db")
        if target.exists():
            raise RuntimeError(f"database backup {target} already exists - not migrating")
        try:
            async with self._connect() as conn:
                await conn.execute("VACUUM INTO ?", (str(target),))
        except sqlite3.Error as e:
            raise RuntimeError(f"database backup to {target} failed - not migrating: {e}") from None
        return target

    async def init(self) -> None:
        # The container runs unprivileged: a bind-mounted data directory
        # owned by root is the usual setup mistake - say so plainly.
        for directory in (self.db_path.parent, self.images_dir):
            try:
                directory.mkdir(parents=True, exist_ok=True)
            except PermissionError:
                pass
            if not os.access(directory, os.W_OK):
                raise RuntimeError(
                    f"{directory} is not writable for this process (uid {os.getuid()}): "
                    f"chown {os.getuid()}:{os.getgid()} the directory mounted there"
                )
        async with self._connect() as conn:
            await conn.execute("PRAGMA journal_mode=WAL")
        # Every schema change on existing data starts with a copy of it.
        current = await self._schema_version()
        if 0 < current < len(MIGRATIONS):
            path = await self.backup(current)
            log.info(
                "database backup before migrating schema %d -> %d: %s",
                current, len(MIGRATIONS), path,
            )
        async with self.write() as conn:
            await conn.execute(
                "CREATE TABLE IF NOT EXISTS schema_version (version INTEGER NOT NULL)"
            )
            cur = await conn.execute("SELECT version FROM schema_version")
            row = await cur.fetchone()
            applied = row[0] if row else 0
            if applied > len(MIGRATIONS):
                raise RuntimeError(
                    f"database schema version {applied} is newer than this server "
                    f"({len(MIGRATIONS)})"
                )
            for script in MIGRATIONS[applied:]:
                for statement in script:
                    await conn.execute(statement)
            if row is None:
                await conn.execute(
                    "INSERT INTO schema_version(version) VALUES (?)", (len(MIGRATIONS),)
                )
            elif applied != len(MIGRATIONS):
                await conn.execute("UPDATE schema_version SET version=?", (len(MIGRATIONS),))

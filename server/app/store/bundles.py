"""Share bundles: encrypted code lists a link can fetch once."""

import sqlite3

from .base import StoreBase
from .errors import BundleExists


class BundlesMixin(StoreBase):
    async def create_bundle(self, token_hash: str, payload: bytes, now: int, expires_at: int) -> None:
        try:
            async with self.write() as conn:
                await conn.execute(
                    "INSERT INTO bundles(token_hash, payload, created_at, expires_at) "
                    "VALUES (?, ?, ?, ?)",
                    (token_hash, payload, now, expires_at),
                )
        except sqlite3.IntegrityError:
            raise BundleExists() from None

    async def find_bundle(self, token_hash: str, now: int) -> bytes | None:
        """Payload of a bundle that has not expired yet."""
        async with self._connect() as conn:
            cur = await conn.execute(
                "SELECT payload FROM bundles WHERE token_hash=? AND expires_at > ?",
                (token_hash, now),
            )
            row = await cur.fetchone()
        return bytes(row[0]) if row else None

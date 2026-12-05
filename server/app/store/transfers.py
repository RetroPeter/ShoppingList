"""Moving an item (and, with a photo, a copy of its files) to another list, and undoing it."""

import asyncio
import json
import shutil
import uuid

import aiosqlite

from .base import StoreBase
from .errors import EmptyText, LabelRequired, NotAPhoto, NotFound, PhotoLimit, TransferError
from .rows import ITEM_SELECT, TRANSFER_TTL, display_label, item_json, text_key


class TransfersMixin(StoreBase):
    async def transfer_item(
        self, source: int, target: int, item_id: int, operation: str,
        expected: dict, resolved: tuple[str, str | None] | None,
        persist: bool | None, now: int, max_persistent: int = 0,
    ) -> dict:
        """Move and edit in one transaction. A receipt makes retries idempotent."""
        if source == target:
            raise TransferError("transfer_same_list", 400)
        request = json.dumps([expected, resolved, persist], sort_keys=True)
        copied: list[tuple[int, str]] = []
        try:
            async with self.write(source) as conn:
                await self._require_list(conn, target)
                replay = await self._receipt_result(conn, operation, (source, target, item_id), request)
                if replay is not None:
                    return replay
                original, original_photo, position = await self._load_original(conn, source, item_id, expected)
                text, emoji = resolved if resolved is not None else (original["text"], original["emoji"])
                photo_id, photo_state = await self._carry_photo(
                    conn, source, target, original_photo, text, emoji, persist, now, max_persistent, copied
                )
                await self._relocate(conn, item_id, target, text, emoji, photo_id)
                if original_photo is not None:
                    # Keep the original photo available throughout the undo window,
                    # even if the configured orphan grace is shorter than that.
                    await self._orphan_unused(conn, [original_photo], now + TRANSFER_TTL)
                result = {
                    "operation_id": operation, "item": await self._fetch_item(conn, item_id),
                    "revision": await self._bump(conn, source),
                    "target_revision": await self._bump(conn, target),
                }
                await self._write_receipt(
                    conn, operation, (source, target, item_id), request, now,
                    {"item": original, "photo_id": original_photo, "position": position},
                    result, photo_state, original_photo,
                )
            return result
        except BaseException:
            await self.drop_uncommitted_files(copied)
            raise

    # --- transfer steps -------------------------------------------------------

    @staticmethod
    async def _require_list(conn: aiosqlite.Connection, list_id: int) -> None:
        cur = await conn.execute("SELECT id FROM lists WHERE id=?", (list_id,))
        if await cur.fetchone() is None:
            raise TransferError("transfer_target_not_found", 404)

    @staticmethod
    async def _receipt_result(
        conn: aiosqlite.Connection, operation: str, route: tuple[int, int, int], request: str
    ) -> dict | None:
        """Result of an earlier identical transfer (a retry), or None for a new one."""
        cur = await conn.execute(
            "SELECT source_id, target_id, item_id, request_json, result_json, undone "
            "FROM item_transfers WHERE operation_id=?", (operation,)
        )
        receipt = await cur.fetchone()
        if receipt is None:
            return None
        if receipt[:3] != route:
            raise TransferError("transfer_not_found", 404)
        if receipt[3] != request or receipt[5]:
            raise TransferError("transfer_changed")
        return json.loads(receipt[4])

    @staticmethod
    async def _load_original(
        conn: aiosqlite.Connection, source: int, item_id: int, expected: dict
    ) -> tuple[dict, int | None, int]:
        """(item as the client saw it, its photo id, its rank in the list)."""
        cur = await conn.execute(f"{ITEM_SELECT} WHERE i.id=? AND i.list_id=?", (item_id, source))
        row = await cur.fetchone()
        if row is None:
            raise NotFound()
        original = item_json(row)
        if original != expected:
            raise TransferError("transfer_changed")
        cur = await conn.execute("SELECT photo_id, position FROM items WHERE id=?", (item_id,))
        photo_id, raw_position = await cur.fetchone()
        # Deletions and transfers leave gaps: Undo needs the rank.
        cur = await conn.execute(
            "SELECT COUNT(*) FROM items WHERE list_id=? AND "
            "(position<? OR (position=? AND id<?))",
            (source, raw_position, raw_position, item_id),
        )
        return original, photo_id, (await cur.fetchone())[0]

    async def _carry_photo(
        self, conn: aiosqlite.Connection, source: int, target: int, original_photo: int | None,
        text: str, emoji: str | None, persist: bool | None, now: int, max_persistent: int,
        copied: list[tuple[int, str]],
    ) -> tuple[int | None, list | None]:
        """Validate the edit; for a photo item copy the photo into the target
        list: (new photo id, [remembered, label]) - both None for a text item."""
        if original_photo is None:
            if persist is not None:
                raise NotAPhoto()
            if not text:
                raise EmptyText()
            return None, None
        cur = await conn.execute(
            "SELECT name, has_thumb, persistent FROM photos WHERE id=? AND list_id=?",
            (original_photo, source),
        )
        old_name, has_thumb, remembered = await cur.fetchone()
        remembered = bool(remembered) if persist is None else persist
        if remembered and not text:
            raise LabelRequired()
        if remembered and not await self._below_limit(conn, target, max_persistent):
            raise PhotoLimit()
        new_name = f"{uuid.uuid4().hex}.jpg"
        copied.append((target, new_name))
        await self._copy_photo_files(source, old_name, target, new_name, bool(has_thumb))
        label = display_label(text, emoji) if remembered else None
        cur = await conn.execute(
            "INSERT INTO photos(list_id,name,has_thumb,label,persistent,created_at) "
            "VALUES (?,?,?,?,?,?) RETURNING id",
            (target, new_name, has_thumb, label, int(remembered), now),
        )
        return (await cur.fetchone())[0], [int(remembered), label]

    async def _copy_photo_files(
        self, source: int, old_name: str, target: int, new_name: str, has_thumb: bool
    ) -> None:
        def copy() -> None:
            destination = self.image_path(target, new_name)
            destination.parent.mkdir(parents=True, exist_ok=True)
            shutil.copyfile(self.image_path(source, old_name), destination)
            if has_thumb:
                shutil.copyfile(self.thumb_path(source, old_name), self.thumb_path(target, new_name))

        # Keep the transaction until the complete image exists. Rollback
        # removes new files; the source files are never modified.
        task = asyncio.create_task(asyncio.to_thread(copy))
        try:
            await asyncio.shield(task)
        except BaseException:
            await task
            raise

    async def _relocate(
        self, conn: aiosqlite.Connection, item_id: int, target: int,
        text: str, emoji: str | None, photo_id: int | None,
    ) -> None:
        try:
            await conn.execute(
                "UPDATE items SET list_id=?,text=?,text_key=?,emoji=?,photo_id=?,position=? WHERE id=?",
                (target, text, text_key(text), emoji, photo_id,
                 await self._end_position(conn, target), item_id),
            )
        except aiosqlite.IntegrityError as exc:
            raise TransferError("transfer_duplicate") from exc

    @staticmethod
    async def _write_receipt(
        conn: aiosqlite.Connection, operation: str, route: tuple[int, int, int], request: str,
        now: int, original: dict, result: dict, photo_state: list | None, original_photo: int | None,
    ) -> None:
        source, target, item_id = route
        await conn.execute(
            "INSERT INTO item_transfers(operation_id,source_id,target_id,item_id,request_json,"
            "original_json,result_json,photo_state_json,created_at,original_photo_id,undone) VALUES (?,?,?,?,?,?,?,?,?,?,0)",
            (operation, source, target, item_id, request, json.dumps(original),
             json.dumps(result), json.dumps(photo_state), now, original_photo),
        )

    # --- undo -----------------------------------------------------------------

    async def undo_transfer(self, source: int, target: int, item_id: int, operation: str, now: int) -> dict:
        async with self.write(source) as conn:
            cur = await conn.execute(
                "SELECT original_json,result_json,photo_state_json,created_at,undone "
                "FROM item_transfers WHERE operation_id=? AND source_id=? AND target_id=? AND item_id=?",
                (operation, source, target, item_id),
            )
            receipt = await cur.fetchone()
            if receipt is None:
                raise TransferError("transfer_not_found", 404)
            original_json, result_json, photo_state_json, created_at, undone = receipt
            if now >= created_at + TRANSFER_TTL:
                raise TransferError("transfer_expired")
            if undone:
                return {"ok": True}
            original = json.loads(original_json)
            moved = json.loads(result_json)["item"]
            cur = await conn.execute(f"{ITEM_SELECT} WHERE i.id=? AND i.list_id=?", (item_id, target))
            row = await cur.fetchone()
            if row is None or item_json(row) != moved:
                raise TransferError("transfer_changed")
            target_photo = moved["photo"]["id"] if moved["photo"] else None
            if target_photo is not None:
                cur = await conn.execute("SELECT persistent,label FROM photos WHERE id=?", (target_photo,))
                state = await cur.fetchone()
                if state is None or list(state) != json.loads(photo_state_json):
                    raise TransferError("transfer_changed")
            item = original["item"]
            try:
                await conn.execute(
                    "UPDATE items SET list_id=?,text=?,text_key=?,emoji=?,created_at=?,author=?,done=?,photo_id=?,position=? WHERE id=?",
                    (source, item["text"], text_key(item["text"]), item["emoji"], item["created_at"],
                     item["author"], int(item["done"]), original["photo_id"], original["position"], item_id),
                )
            except aiosqlite.IntegrityError as exc:
                raise TransferError("transfer_duplicate") from exc
            if original["photo_id"] is not None:
                cur = await conn.execute("UPDATE photos SET orphaned_at=NULL WHERE id=? AND list_id=? RETURNING id", (original["photo_id"], source))
                if await cur.fetchone() is None:
                    raise TransferError("transfer_changed")
            # Insert at the original position without colliding with newly added
            # or reordered entries. Other entries keep their relative order.
            cur = await conn.execute("SELECT id FROM items WHERE list_id=? AND id<>? ORDER BY position,id", (source, item_id))
            order = [r[0] for r in await cur.fetchall()]
            order.insert(min(original["position"], len(order)), item_id)
            await conn.executemany("UPDATE items SET position=? WHERE id=?", [(i, id_) for i, id_ in enumerate(order)])
            if target_photo is not None:
                # A library photo reused by another person remains available.
                await conn.execute(
                    "UPDATE photos SET persistent=0,label=NULL WHERE id=? AND NOT EXISTS "
                    "(SELECT 1 FROM items WHERE photo_id=?)", (target_photo, target_photo),
                )
                await self._orphan_unused(conn, [target_photo], now)
            await conn.execute("UPDATE item_transfers SET undone=1 WHERE operation_id=?", (operation,))
            await self._bump(conn, source)
            await self._bump(conn, target)
        return {"ok": True}

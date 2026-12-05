"""Items: add, edit, check off, reorder, delete, and move to another list."""

import time

from fastapi import APIRouter, Depends, HTTPException

from ..emojis import resolve
from ..store import ListRow
from .deps import Context, get_ctx, target_list, writable_list
from .schemas import AddIn, MoveIn, PatchIn, TransferIn, UndoTransferIn
from .text import check_length, normalize_author, resolve_text, split_bulk

router = APIRouter()


@router.post("/items")
async def add_items(
    body: AddIn, row: ListRow = Depends(writable_list), ctx: Context = Depends(get_ctx)
):
    """Bulk-capable: text is split on commas, semicolons and newlines.

    Duplicates (case-insensitive) of open items are skipped and counted. A
    duplicate of a checked-off item brings that item back (done=false) and
    counts as created. With photo_id: exactly one item with that photo of
    this list (suggestion, undo), text as given or the photo's label.
    """
    author = normalize_author(body.author)
    now = int(time.time())
    if body.photo_id is not None:
        text_emoji = None if body.text is None else resolve_text(body.text)
        if text_emoji:
            check_length(text_emoji[0])
        item, revision = await ctx.store.add_photo_item(
            row.id, body.photo_id, text_emoji, author, now, resolve
        )
        ctx.notifier.notify(row.id)
        return {"created": [item], "skipped": 0, "revision": revision}
    # A typed emoji is taken out of the text first: "🍕 Pizza" and "Pizza"
    # are the same item for the duplicate check.
    resolved = [resolve(t) for t in split_bulk(body.text or "")]
    if not resolved:
        raise HTTPException(status_code=400, detail="empty text")
    for text, _ in resolved:
        check_length(text)
    created, skipped, revision = await ctx.store.add_items(row.id, resolved, author, now)
    if created:
        ctx.notifier.notify(row.id)
    return {"created": created, "skipped": skipped, "revision": revision}


@router.patch("/items/{item_id}")
async def update_item(
    item_id: int, body: PatchIn, row: ListRow = Depends(writable_list),
    ctx: Context = Depends(get_ctx),
):
    """Rename (text), check off (done), remember the photo (persist)."""
    if body.text is None and body.done is None and body.persist is None:
        raise HTTPException(status_code=400, detail="nothing to change")
    text_emoji = None
    if body.text is not None:
        text_emoji = resolve_text(body.text)
        check_length(text_emoji[0])
    item = await ctx.store.update_item(
        row.id, item_id, text_emoji, body.done,
        persist=body.persist, max_persistent=ctx.settings.max_persistent_photos,
    )
    ctx.notifier.notify(row.id)
    return item


@router.post("/items/{item_id}/move")
async def move_item(
    item_id: int, body: MoveIn, row: ListRow = Depends(writable_list),
    ctx: Context = Depends(get_ctx),
):
    """Shared order: the item goes right after `after` (null = first)."""
    if body.after == item_id:
        raise HTTPException(status_code=400, detail="cannot move an item after itself")
    revision = await ctx.store.move_item(row.id, item_id, body.after)
    ctx.notifier.notify(row.id)
    return {"ok": True, "revision": revision}


@router.delete("/items/{item_id}")
async def delete_item(item_id: int, row: ListRow = Depends(writable_list), ctx: Context = Depends(get_ctx)):
    """Its photo stays while remembered or used; else the cleanup task
    removes it after the grace time (undo re-adds it until then)."""
    revision = await ctx.store.delete_item(row.id, item_id, int(time.time()))
    ctx.notifier.notify(row.id)
    return {"ok": True, "revision": revision}


@router.delete("/items")
async def delete_done(
    done: bool = False, row: ListRow = Depends(writable_list), ctx: Context = Depends(get_ctx)
):
    """Remove all checked-off items. done=true is required on purpose:
    a bare DELETE /items must not be able to wipe the list."""
    if not done:
        raise HTTPException(status_code=400, detail="only done=true is supported")
    removed, revision = await ctx.store.delete_done(row.id, int(time.time()))
    if removed:
        ctx.notifier.notify(row.id)
    return {"ok": True, "removed": removed, "revision": revision}


@router.post("/items/{item_id}/transfer")
async def transfer_item(
    item_id: int, body: TransferIn, row: ListRow = Depends(writable_list),
    target: ListRow = Depends(target_list), ctx: Context = Depends(get_ctx),
):
    resolved = None if body.text is None else resolve_text(body.text)
    if resolved is not None:
        check_length(resolved[0])
    result = await ctx.store.transfer_item(
        row.id, target.id, item_id, body.operation_id.hex, body.expected.model_dump(),
        resolved, body.persist, int(time.time()), ctx.settings.max_persistent_photos,
    )
    ctx.notifier.notify(row.id)
    ctx.notifier.notify(target.id)
    return result


@router.post("/items/{item_id}/transfer/undo")
async def undo_transfer(
    item_id: int, body: UndoTransferIn, row: ListRow = Depends(writable_list),
    target: ListRow = Depends(target_list), ctx: Context = Depends(get_ctx),
):
    result = await ctx.store.undo_transfer(row.id, target.id, item_id, body.operation_id.hex, int(time.time()))
    ctx.notifier.notify(row.id)
    ctx.notifier.notify(target.id)
    return result

"""Store-level behaviour of moving items between lists (no HTTP layer)."""
import shutil
import uuid

import pytest

from app.store import TRANSFER_TTL, EmptyText, LabelRequired, NotAPhoto, PhotoLimit, TransferError

pytestmark = pytest.mark.anyio
NOW = 1_000_000


async def two_lists(store):
    return await store.create_list("a" * 64, "Food", NOW), await store.create_list("b" * 64, "Clothes", NOW)


async def add_text(store, list_id, text):
    created, _, _ = await store.add_items(list_id, [(text, None)], "Alex", NOW)
    return created[0]


async def add_photo(store, list_id, caption="Milk", persist=False, thumb=False):
    name = f"{uuid.uuid4().hex}.jpg"
    path = store.image_path(list_id, name)
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_bytes(b"\xff\xd8\xff-jpeg")
    item, _, _ = await store.add_photo(list_id, caption, None, "Alex", name, NOW, persist=persist)
    if thumb:
        await store.set_thumb(list_id, item["photo"]["id"], lambda n: store.thumb_path(list_id, n).write_bytes(b"thumb"))
        item = (await store.get_list(list_id))[1][-1]
    return item


def op():
    return uuid.uuid4().hex


async def move(store, source, target, item, operation=None, resolved=None, persist=None, now=NOW):
    return await store.transfer_item(
        source, target, item["id"], operation or op(), item, resolved, persist, now
    )


async def test_text_item_moves_and_bumps_both_revisions(store):
    source, target = await two_lists(store)
    item = await add_text(store, source, "Milk")
    result = await move(store, source, target, item)
    assert result["item"]["text"] == "Milk"
    assert (await store.get_list(source))[1] == []
    assert [i["text"] for i in (await store.get_list(target))[1]] == ["Milk"]
    assert result["revision"] == await store.revision(source)
    assert result["target_revision"] == await store.revision(target)


async def test_retry_with_same_operation_returns_the_same_result(store):
    source, target = await two_lists(store)
    item = await add_text(store, source, "Milk")
    operation = op()
    first = await move(store, source, target, item, operation)
    assert await move(store, source, target, item, operation) == first
    assert len((await store.get_list(target))[1]) == 1
    with pytest.raises(TransferError, match="transfer_changed"):
        await move(store, source, target, item, operation, resolved=("Other", None))


async def test_same_list_and_unknown_target_are_rejected(store):
    source, _ = await two_lists(store)
    item = await add_text(store, source, "Milk")
    with pytest.raises(TransferError) as same:
        await move(store, source, source, item)
    assert (same.value.status, str(same.value)) == (400, "transfer_same_list")
    with pytest.raises(TransferError) as missing:
        await move(store, source, 9999, item)
    assert (missing.value.status, str(missing.value)) == (404, "transfer_target_not_found")


async def test_changed_item_and_duplicate_leave_everything_untouched(store):
    source, target = await two_lists(store)
    item = await add_text(store, source, "Milk")
    await add_text(store, target, "Milk")
    stale = {**item, "text": "Old"}
    with pytest.raises(TransferError, match="transfer_changed"):
        await store.transfer_item(source, target, item["id"], op(), stale, None, None, NOW)
    with pytest.raises(TransferError, match="transfer_duplicate"):
        await move(store, source, target, item)
    assert [i["text"] for i in (await store.get_list(source))[1]] == ["Milk"]
    assert len((await store.get_list(target))[1]) == 1


async def test_text_validation_errors(store):
    source, target = await two_lists(store)
    item = await add_text(store, source, "Milk")
    with pytest.raises(EmptyText):
        await move(store, source, target, item, resolved=("", None))
    with pytest.raises(NotAPhoto):
        await move(store, source, target, item, persist=True)


async def test_photo_moves_as_a_copy_and_undo_restores_the_original(store):
    source, target = await two_lists(store)
    item = await add_photo(store, source, thumb=True)
    original = store.image_path(source, item["photo"]["name"])
    result = await move(store, source, target, item)
    moved = result["item"]
    assert moved["photo"]["name"] != item["photo"]["name"]
    assert store.image_path(target, moved["photo"]["name"]).read_bytes() == original.read_bytes()
    assert store.thumb_path(target, moved["photo"]["name"]).read_bytes() == b"thumb"
    assert original.exists()
    undone = await store.undo_transfer(source, target, item["id"], result["operation_id"], NOW + 1)
    assert undone == {"ok": True}
    assert [i["id"] for i in (await store.get_list(source))[1]] == [item["id"]]
    assert (await store.get_list(target))[1] == []
    assert await store.undo_transfer(source, target, item["id"], result["operation_id"], NOW + 2) == {"ok": True}


async def test_remembered_photo_needs_a_label_and_room(store):
    source, target = await two_lists(store)
    item = await add_photo(store, source, caption="", persist=False)
    with pytest.raises(LabelRequired):
        await move(store, source, target, item, persist=True)
    labeled = await add_photo(store, source, caption="Cake")
    await store.transfer_item(source, target, labeled["id"], op(), labeled, None, True, NOW, 1)
    again = await add_photo(store, source, caption="Pie")
    with pytest.raises(PhotoLimit):
        await store.transfer_item(source, target, again["id"], op(), again, None, True, NOW, 1)


async def test_failed_copy_removes_new_files_and_changes_nothing(store, monkeypatch):
    source, target = await two_lists(store)
    item = await add_photo(store, source, thumb=True)
    real = shutil.copyfile

    def failing(src, dest):
        if str(src).endswith(".thumb.jpg"):
            raise OSError("disk full")
        return real(src, dest)

    monkeypatch.setattr(shutil, "copyfile", failing)
    with pytest.raises(OSError, match="disk full"):
        await move(store, source, target, item)
    assert (await store.get_list(source))[1] == [item]
    assert (await store.get_list(target))[1] == []
    assert sorted(p.name for p in store.images_dir.rglob("*.jpg")) == sorted(
        [item["photo"]["name"], item["photo"]["name"][:-4] + ".thumb.jpg"]
    )


async def test_undo_window_and_position(store):
    source, target = await two_lists(store)
    first = await add_text(store, source, "First")
    middle = await add_text(store, source, "Middle")
    await add_text(store, source, "Last")
    result = await move(store, source, target, middle)
    await store.delete_item(source, first["id"], NOW)
    await store.undo_transfer(source, target, middle["id"], result["operation_id"], NOW + 1)
    assert [i["text"] for i in (await store.get_list(source))[1]] == ["Last", "Middle"]  # rank 1 of 2 remaining, clipped to the end
    again = await move(store, source, target, middle)
    with pytest.raises(TransferError, match="transfer_expired"):
        await store.undo_transfer(source, target, middle["id"], again["operation_id"], NOW + TRANSFER_TTL)
    with pytest.raises(TransferError) as unknown:
        await store.undo_transfer(source, target, middle["id"], op(), NOW)
    assert unknown.value.status == 404

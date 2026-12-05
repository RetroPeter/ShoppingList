"""Moving edits and both lists commit together; retries and undo are safe."""
import uuid
import pytest
from tests.test_api import client, h, new_list, JPEG

pytestmark = pytest.mark.anyio
TARGET = "X-ShoppingList-Target-List"

async def setup_item(c, text="Milch"):
    source, target = await new_list(c, "Food"), await new_list(c, "Clothes")
    item = (await c.post("/items", headers=h(source), json={"text": text, "author": "Alex"})).json()["created"][0]
    return source, target, item

def headers(source, target):
    return {**h(source), TARGET: target}

def body(item, **extra):
    return {"operation_id": uuid.uuid4().hex, "expected": item, **extra}

async def snapshot(c, code):
    return (await c.get("/list", headers=h(code))).json()

async def transfer(c, source, target, item, payload):
    return await c.post(f'/items/{item["id"]}/transfer', headers=headers(source, target), json=payload)

async def undo(c, source, target, item, payload):
    return await c.post(f'/items/{item["id"]}/transfer/undo', headers=headers(source, target), json={"operation_id": payload["operation_id"]})

async def test_transfer_preserves_identity_metadata_done_and_undo_restores_edit(client):
    source, target, item = await setup_item(client)
    await client.patch(f'/items/{item["id"]}', headers=h(source), json={"done": True})
    item = (await snapshot(client, source))["items"][0]
    payload = body(item, text="👕 Hemd, blau")
    before_source, before_target = await snapshot(client, source), await snapshot(client, target)
    result = await transfer(client, source, target, item, payload)
    assert result.status_code == 200, result.text
    moved = (await snapshot(client, target))["items"]
    assert len(moved) == 1
    assert moved[0] == {**item, "text": "Hemd, blau", "emoji": "👕"}
    assert (await snapshot(client, source))["items"] == []
    assert (await snapshot(client, source))["revision"] > before_source["revision"]
    assert (await snapshot(client, target))["revision"] > before_target["revision"]
    assert (await undo(client, source, target, item, payload)).status_code == 200
    assert (await snapshot(client, source))["items"] == [item]
    assert (await snapshot(client, target))["items"] == []

async def test_duplicate_target_does_not_edit_or_remove_source(client):
    source, target, item = await setup_item(client)
    await client.post('/items', headers=h(target), json={"text": "Shirt"})
    result = await transfer(client, source, target, item, body(item, text="Shirt"))
    assert result.status_code == 409
    assert result.json()["detail"] == "transfer_duplicate"
    assert (await snapshot(client, source))["items"] == [item]
    assert len((await snapshot(client, target))["items"]) == 1

async def test_stale_editor_does_not_overwrite_another_clients_change(client):
    source, target, item = await setup_item(client)
    await client.patch(f'/items/{item["id"]}', headers=h(source), json={"text": "Water"})
    result = await transfer(client, source, target, item, body(item))
    assert result.status_code == 409
    assert result.json()["detail"] == "transfer_changed"
    assert (await snapshot(client, source))["items"][0]["text"] == "Water"
    assert (await snapshot(client, target))["items"] == []

async def test_retry_and_undo_are_idempotent(client):
    source, target, item = await setup_item(client)
    payload = body(item)
    first = await transfer(client, source, target, item, payload)
    assert first.status_code == 200, first.text
    before = await snapshot(client, target)
    again = await transfer(client, source, target, item, payload)
    assert again.status_code == 200
    assert again.json() == first.json()
    assert await snapshot(client, target) == before
    assert (await undo(client, source, target, item, payload)).status_code == 200
    before = await snapshot(client, source)
    assert (await undo(client, source, target, item, payload)).status_code == 200
    assert await snapshot(client, source) == before

async def test_undo_does_not_overwrite_target_edits(client):
    source, target, item = await setup_item(client)
    payload = body(item)
    assert (await transfer(client, source, target, item, payload)).status_code == 200
    await client.patch(f'/items/{item["id"]}', headers=h(target), json={"done": True})
    response = await undo(client, source, target, item, payload)
    assert response.status_code == 409
    assert response.json()["detail"] == "transfer_changed"
    assert (await snapshot(client, source))["items"] == []
    assert (await snapshot(client, target))["items"][0]["done"] is True

async def test_both_codes_required_and_same_list_rejected(client):
    source, target, item = await setup_item(client)
    assert (await transfer(client, source, "invalid", item, body(item))).status_code == 404
    assert (await transfer(client, "invalid", target, item, body(item))).status_code == 404
    assert (await transfer(client, source, source, item, body(item))).status_code == 400
    assert (await snapshot(client, source))["items"] == [item]

async def test_photo_copy_keeps_source_library_and_shared_photo_and_undo(client):
    source, target = await new_list(client), await new_list(client)
    uploaded = await client.post('/photos?text=Milk&persist=true&author=Alex', headers={**h(source), "Content-Type": "image/jpeg"}, content=JPEG)
    item = uploaded.json()["created"][0]
    await client.put(f'/photos/{item["photo"]["id"]}/thumb', headers={**h(source), "Content-Type": "image/jpeg"}, content=JPEG)
    await client.post('/items', headers=h(source), json={"photo_id": item["photo"]["id"], "text": "Other"})
    item = (await snapshot(client, source))["items"][0]
    payload = body(item, text="Shirt", persist=True)
    result = await transfer(client, source, target, item, payload)
    assert result.status_code == 200, result.text
    destination = await snapshot(client, target)
    photo = destination["items"][0]["photo"]
    assert photo["id"] != item["photo"]["id"]
    assert photo["thumb"] is True
    assert (await client.get(f'/images/{photo["name"]}', headers=h(target))).content == JPEG
    assert (await client.get(f'/images/{photo["name"]}?size=thumb', headers=h(target))).content == JPEG
    assert len(destination["photos"]) == 1
    assert len((await snapshot(client, source))["photos"]) == 1
    assert (await undo(client, source, target, item, payload)).status_code == 200
    restored = await snapshot(client, source)
    assert restored["items"][0] == item
    assert len(restored["items"]) == 2
    assert (await snapshot(client, target))["photos"] == []

async def test_receipt_cannot_be_used_with_another_destination(client):
    source, target, item = await setup_item(client)
    other = await new_list(client)
    payload = body(item)
    assert (await transfer(client, source, target, item, payload)).status_code == 200
    assert (await undo(client, source, other, item, payload)).status_code == 404
    assert len((await snapshot(client, target))["items"]) == 1

async def test_undo_restores_the_original_position(client):
    source, target, first = await setup_item(client, "First")
    middle = (await client.post('/items', headers=h(source), json={"text": "Middle"})).json()["created"][0]
    await client.post('/items', headers=h(source), json={"text": "Last"})
    payload = body(middle)
    assert (await transfer(client, source, target, middle, payload)).status_code == 200
    await client.post('/items', headers=h(source), json={"text": "New"})
    assert (await undo(client, source, target, middle, payload)).status_code == 200
    assert [i["text"] for i in (await snapshot(client, source))["items"]] == ["First", "Middle", "Last", "New"]

async def test_expired_receipt_rejects_undo_and_is_cleaned(client):
    from app.cleanup import run_once
    from app.notifier import Notifier
    import time
    source, target, item = await setup_item(client)
    payload = body(item)
    assert (await transfer(client, source, target, item, payload)).status_code == 200
    store = client.app.state.ctx.store
    async with store.write() as conn:
        await conn.execute('UPDATE item_transfers SET created_at=0')
    response = await undo(client, source, target, item, payload)
    assert response.status_code == 409
    assert response.json()["detail"] == "transfer_expired"
    await run_once(store, Notifier(), client.app.state.ctx.settings, int(time.time()))
    async with store._read() as conn:
        assert (await (await conn.execute('SELECT COUNT(*) FROM item_transfers')).fetchone())[0] == 0
    assert (await snapshot(client, source))["items"] == []
    assert len((await snapshot(client, target))["items"]) == 1

async def test_copy_failure_rolls_back_database_and_new_files(client, monkeypatch):
    import shutil
    source, target = await new_list(client), await new_list(client)
    item = (await client.post('/photos?text=Milk', headers={**h(source), "Content-Type":"image/jpeg"}, content=JPEG)).json()["created"][0]
    await client.put(f'/photos/{item["photo"]["id"]}/thumb', headers={**h(source), "Content-Type":"image/jpeg"}, content=JPEG)
    item = (await snapshot(client, source))["items"][0]
    real_copy = shutil.copyfile
    def failing_copy(src, dest):
        if str(src).endswith('.thumb.jpg'):
            raise OSError('test disk full')
        return real_copy(src, dest)
    monkeypatch.setattr(shutil, 'copyfile', failing_copy)
    with pytest.raises(OSError, match='test disk full'):
        await transfer(client, source, target, item, body(item))
    assert (await snapshot(client, source))["items"] == [item]
    assert (await snapshot(client, target))["items"] == []
    images = list(client.app.state.ctx.settings.images_dir.rglob('*.jpg'))
    assert len(images) == 2

async def test_migration_preserves_lists_from_released_schema(tmp_path):
    import sqlite3
    from app.store import Store, MIGRATIONS
    path = tmp_path/'released.db'
    with sqlite3.connect(path) as conn:
        conn.execute('CREATE TABLE schema_version (version INTEGER NOT NULL)')
        conn.execute('INSERT INTO schema_version VALUES (1)')
        for sql in MIGRATIONS[0]: conn.execute(sql)
        conn.execute("INSERT INTO lists(id,key_hash,name,revision,created_at,last_access_at) VALUES (1,'hash','Existing',3,1,1)")
        conn.execute("INSERT INTO items(list_id,text,text_key,created_at,done,position) VALUES (1,'Milk','milk',1,0,0)")
    store = Store(path, tmp_path/'images')
    await store.init()
    name, items, _, revision = await store.get_list(1)
    assert (name, revision, items[0]['text']) == ('Existing', 3, 'Milk')
    with sqlite3.connect(path) as conn:
        assert conn.execute('SELECT COUNT(*) FROM item_transfers').fetchone()[0] == 0

async def test_native_client_may_omit_null_snapshot_fields(client):
    source, target, item = await setup_item(client, "A special item")
    expected = {key: value for key, value in item.items() if value is not None}
    response = await transfer(client, source, target, item, body(expected))
    assert response.status_code == 200, response.text

async def test_cancellation_reported_after_commit_does_not_delete_committed_photo(client, monkeypatch):
    import asyncio
    from contextlib import asynccontextmanager
    source, target = await new_list(client), await new_list(client)
    item = (await client.post('/photos?text=Milk', headers={**h(source), "Content-Type":"image/jpeg"}, content=JPEG)).json()["created"][0]
    store = client.app.state.ctx.store
    real_write = store.write
    @asynccontextmanager
    async def canceled_after_commit(list_id=None):
        async with real_write(list_id) as conn:
            yield conn
        raise asyncio.CancelledError()
    monkeypatch.setattr(store, 'write', canceled_after_commit)
    try:
        with pytest.raises(RuntimeError, match='No response returned'):
            await transfer(client, source, target, item, body(item))
    finally:
        monkeypatch.setattr(store, 'write', real_write)
    moved = (await snapshot(client, target))["items"][0]
    assert (await client.get(f'/images/{moved["photo"]["name"]}', headers=h(target))).content == JPEG

async def test_undo_restores_order_after_an_earlier_transfer_left_a_gap(client):
    source, target, first = await setup_item(client, "First")
    middle = (await client.post('/items', headers=h(source), json={"text": "Middle"})).json()["created"][0]
    await client.post('/items', headers=h(source), json={"text": "Last"})
    assert (await transfer(client, source, target, first, body(first))).status_code == 200
    payload = body(middle)
    assert (await transfer(client, source, target, middle, payload)).status_code == 200
    assert (await undo(client, source, target, middle, payload)).status_code == 200
    assert [i['text'] for i in (await snapshot(client, source))['items']] == ['Middle', 'Last']

@pytest.mark.parametrize('shared', [False, True])
async def test_original_photo_remains_available_if_orphaned_later(client, shared):
    import time
    source, target = await new_list(client), await new_list(client)
    item = (await client.post('/photos?text=Milk&persist=true', headers={**h(source), 'Content-Type': 'image/jpeg'}, content=JPEG)).json()['created'][0]
    photo = item['photo']
    if shared:
        other = (await client.post('/items', headers=h(source), json={'photo_id': photo['id'], 'text': 'Other'})).json()['created'][0]
    payload = body(item, persist=False)
    assert (await transfer(client, source, target, item, payload)).status_code == 200
    assert (await client.delete(f'/photos/{photo["id"]}', headers=h(source))).status_code == 200
    if shared:
        assert (await client.delete(f'/items/{other["id"]}', headers=h(source))).status_code == 200
    store = client.app.state.ctx.store
    await store.delete_orphaned_photos(int(time.time()) + 10)
    response = await undo(client, source, target, item, payload)
    assert response.status_code == 200, response.text
    assert (await client.get(f'/images/{photo["name"]}', headers=h(source))).content == JPEG

import os
import sqlite3
from datetime import datetime, timezone

import aiosqlite
import pytest

from app import codes
from app.store import schema as schema_module
from app.emojis import resolve
from app.store import (
    DAY,
    MIGRATIONS,
    Conflict,
    EmptyText,
    LabelRequired,
    ListRow,
    NotAPhoto,
    NotFound,
    PhotoLimit,
    Store,
)

pytestmark = pytest.mark.anyio

NOW = 1_800_000_000
IMG_A = "a" * 32 + ".jpg"
IMG_B = "b" * 32 + ".jpg"


async def new_list(store, name="Test", now=NOW):
    key = codes.hash_code(codes.normalize(codes.generate()))
    return await store.create_list(key, name, now), key


async def texts(store, list_id):
    _, items, _, _ = await store.get_list(list_id)
    return [(i["text"], i["done"]) for i in items]


# --- schema / lists -------------------------------------------------------


async def test_init_is_idempotent(tmp_path):
    s = Store(tmp_path / "db.sqlite", tmp_path / "img")
    await s.init()
    lid, _ = await new_list(s)
    await s.init()
    assert (await s.get_list(lid))[0] == "Test"
    assert (tmp_path / "img").is_dir()
    conn = sqlite3.connect(tmp_path / "db.sqlite")
    try:
        assert conn.execute("SELECT version FROM schema_version").fetchall() == [(len(MIGRATIONS),)]
    finally:
        conn.close()


async def test_create_and_find_list(store):
    lid, key = await new_list(store, "Familie")
    row = await store.find_list(key)
    assert row == ListRow(id=lid, name="Familie", revision=0, created_at=NOW, last_access_at=NOW)
    assert await store.find_list("0" * 64) is None
    assert await store.get_list(lid) == ("Familie", [], [], 0)


async def test_duplicate_key_hash_conflict(store):
    _, key = await new_list(store)
    with pytest.raises(Conflict):
        await store.create_list(key, "Other", NOW)


async def test_rename_bumps_revision(store):
    lid, key = await new_list(store)
    assert await store.rename(lid, "Neu") == 1
    assert await store.get_list(lid) == ("Neu", [], [], 1)
    assert (await store.find_list(key)).name == "Neu"


async def test_unknown_list(store):
    with pytest.raises(NotFound):
        await store.get_list(999)
    with pytest.raises(NotFound):
        await store.rename(999, "x")
    with pytest.raises(NotFound):
        await store.add_items(999, [("Milch", None)], None, NOW)
    with pytest.raises(NotFound):
        await store.add_photo(999, "", None, None, IMG_A, NOW)
    with pytest.raises(NotFound):
        await store.add_photo_item(999, 1, None, None, NOW, resolve)
    with pytest.raises(NotFound):
        await store.delete_done(999, NOW)
    assert await store.revision(999) is None


async def test_touch_throttled(store):
    lid, key = await new_list(store)
    await store.touch(lid, NOW + 3600)  # exactly 1 h: not older than 1 h
    assert (await store.find_list(key)).last_access_at == NOW
    await store.touch(lid, NOW + 3601)
    assert (await store.find_list(key)).last_access_at == NOW + 3601
    await store.touch(lid, NOW + 3601 + 1800)
    assert (await store.find_list(key)).last_access_at == NOW + 3601
    # touching does not change the revision
    assert await store.revision(lid) == 0


# --- items ----------------------------------------------------------------


async def test_add_items_created_and_skipped(store):
    lid, _ = await new_list(store)
    created, skipped, rev = await store.add_items(
        lid, [("Tomaten", "🍅"), ("Käse", "🧀"), ("tomaten", "🍅")], "Anna", NOW
    )
    assert skipped == 1
    assert rev == 1
    assert [(c["text"], c["emoji"], c["author"], c["done"], c["photo"]) for c in created] == [
        ("Tomaten", "🍅", "Anna", False, None),
        ("Käse", "🧀", "Anna", False, None),
    ]
    assert all(isinstance(c["id"], int) and c["created_at"] == NOW for c in created)
    # all duplicates: no revision bump
    created, skipped, rev = await store.add_items(lid, [("TOMATEN", None)], None, NOW)
    assert (created, skipped, rev) == ([], 1, 1)
    name, items, _, rev = await store.get_list(lid)
    assert [i["text"] for i in items] == ["Tomaten", "Käse"]
    assert rev == 1


async def test_add_items_empty_raises(store):
    lid, _ = await new_list(store)
    with pytest.raises(EmptyText):
        await store.add_items(lid, [], None, NOW)


async def test_same_text_allowed_in_two_lists(store):
    a, _ = await new_list(store)
    b, _ = await new_list(store)
    ca, _, _ = await store.add_items(a, [("Milch", "🥛")], None, NOW)
    cb, sb, _ = await store.add_items(b, [("Milch", "🥛")], None, NOW)
    assert len(ca) == 1 and len(cb) == 1 and sb == 0


async def test_revive_done_item(store):
    lid, _ = await new_list(store)
    (item,), _, _ = await store.add_items(lid, [("Milch", None)], "Anna", NOW)
    await store.update_item(lid, item["id"], None, True)
    created, skipped, rev = await store.add_items(lid, [("milch", "🥛")], "Ben", NOW + 5)
    assert skipped == 0
    assert len(created) == 1
    revived = created[0]
    assert revived["id"] == item["id"]
    assert revived["done"] is False
    assert revived["author"] == "Ben"
    assert revived["emoji"] == "🥛"
    assert revived["created_at"] == NOW + 5
    assert revived["text"] == "Milch"
    assert rev == 3


async def test_revive_only_within_list(store):
    a, _ = await new_list(store)
    b, _ = await new_list(store)
    (item,), _, _ = await store.add_items(a, [("Milch", None)], None, NOW)
    await store.update_item(a, item["id"], None, True)
    created, _, _ = await store.add_items(b, [("Milch", None)], None, NOW)
    assert created[0]["id"] != item["id"]
    assert await texts(store, a) == [("Milch", True)]


async def test_update_item(store):
    lid, _ = await new_list(store)
    (item,), _, _ = await store.add_items(lid, [("Milch", None)], "Anna", NOW)
    updated = await store.update_item(lid, item["id"], ("Hafermilch", "🥛"), None)
    assert updated["text"] == "Hafermilch" and updated["emoji"] == "🥛"
    assert updated["author"] == "Anna"
    updated = await store.update_item(lid, item["id"], None, True)
    assert updated["done"] is True and updated["text"] == "Hafermilch"
    updated = await store.update_item(lid, item["id"], ("Milch", None), False)
    assert (updated["text"], updated["done"]) == ("Milch", False)
    assert await store.revision(lid) == 4


async def test_update_item_errors(store):
    lid, _ = await new_list(store)
    created, _, _ = await store.add_items(lid, [("Milch", None), ("Käse", None)], None, NOW)
    milch, kaese = created
    with pytest.raises(Conflict):
        await store.update_item(lid, kaese["id"], ("MILCH", None), None)
    with pytest.raises(EmptyText):
        await store.update_item(lid, kaese["id"], ("", None), None)
    with pytest.raises(NotFound):
        await store.update_item(lid, 12345, None, True)
    with pytest.raises(ValueError):
        await store.update_item(lid, milch["id"], None, None)
    # failed updates change nothing
    assert await store.revision(lid) == 1
    assert await texts(store, lid) == [("Milch", False), ("Käse", False)]


async def test_delete_item_and_done(store):
    lid, _ = await new_list(store)
    created, _, _ = await store.add_items(
        lid, [("A", None), ("B", None), ("C", None)], None, NOW
    )
    assert await store.delete_item(lid, created[0]["id"], NOW) == 2
    with pytest.raises(NotFound):
        await store.delete_item(lid, created[0]["id"], NOW)
    # nothing done: no bump
    assert await store.delete_done(lid, NOW) == (0, 2)
    await store.update_item(lid, created[1]["id"], None, True)
    assert await store.delete_done(lid, NOW) == (1, 4)
    assert await texts(store, lid) == [("C", False)]


# --- photos ---------------------------------------------------------------


async def photo_rows(store):
    conn = sqlite3.connect(store.db_path)
    try:
        return conn.execute(
            "SELECT id, list_id, name, has_thumb, label, persistent, orphaned_at "
            "FROM photos ORDER BY id"
        ).fetchall()
    finally:
        conn.close()


async def test_schema_photos_table(store):
    conn = sqlite3.connect(store.db_path)
    try:
        item_cols = [r[1] for r in conn.execute("PRAGMA table_info(items)")]
        photo_cols = [r[1] for r in conn.execute("PRAGMA table_info(photos)")]
    finally:
        conn.close()
    assert "photo_id" in item_cols
    assert photo_cols == [
        "id", "list_id", "name", "has_thumb", "label", "persistent", "created_at", "orphaned_at",
    ]


async def test_photos(store, tmp_path):
    lid, _ = await new_list(store)
    path = store.image_path(lid, IMG_A)
    assert path == tmp_path / "images" / str(lid) / IMG_A
    assert store.thumb_path(lid, IMG_A) == tmp_path / "images" / str(lid) / ("a" * 32 + ".thumb.jpg")
    item, rev, limited = await store.add_photo(lid, "Dieses Brot", "🍞", "Anna", IMG_A, NOW)
    assert rev == 1 and limited is False
    assert (item["text"], item["emoji"], item["author"], item["done"]) == (
        "Dieses Brot", "🍞", "Anna", False,
    )
    assert item["photo"] == {"id": item["photo"]["id"], "name": IMG_A, "thumb": False}
    # not remembered: not in the library
    _, items, photos, _ = await store.get_list(lid)
    assert items == [item] and photos == []
    # photos may share a caption with each other and with a text item
    await store.add_photo(lid, "Dieses Brot", "🍞", None, IMG_B, NOW)
    created, skipped, _ = await store.add_items(lid, [("Dieses Brot", "🍞")], None, NOW)
    assert len(created) == 1 and skipped == 0
    # photo items may drop their caption
    updated = await store.update_item(lid, item["id"], ("", None), None)
    assert updated["text"] == "" and updated["photo"]["name"] == IMG_A


async def test_add_photo_persist_and_limit(store):
    lid, _ = await new_list(store)
    item, _, limited = await store.add_photo(
        lid, "Brot", "🍞", None, IMG_A, NOW, persist=True, max_persistent=1
    )
    assert limited is False
    _, _, photos, _ = await store.get_list(lid)
    assert photos == [{"id": item["photo"]["id"], "name": IMG_A, "label": "🍞 Brot",
                       "thumb": False, "created_at": NOW}]
    # over the limit: the item is created, the photo just not remembered
    item2, rev, limited = await store.add_photo(
        lid, "Käse", None, None, IMG_B, NOW + 1, persist=True, max_persistent=1
    )
    assert limited is True and rev == 2 and item2["text"] == "Käse"
    _, items, photos, _ = await store.get_list(lid)
    assert len(items) == 2 and [p["name"] for p in photos] == [IMG_A]
    # 0 = unlimited; newest first
    img_c = "c" * 32 + ".jpg"
    _, _, limited = await store.add_photo(lid, "Wurst", None, None, img_c, NOW + 2, persist=True)
    assert limited is False
    _, _, photos, _ = await store.get_list(lid)
    assert [p["label"] for p in photos] == ["Wurst", "🍞 Brot"]
    # remembering needs a label
    with pytest.raises(LabelRequired):
        await store.add_photo(lid, "", None, None, "d" * 32 + ".jpg", NOW, persist=True)


async def test_set_thumb(store):
    lid, _ = await new_list(store)
    other, _ = await new_list(store)
    item, _, _ = await store.add_photo(lid, "", None, None, IMG_A, NOW)
    pid = item["photo"]["id"]
    with pytest.raises(NotFound):
        await store.set_thumb(other, pid)
    with pytest.raises(NotFound):
        await store.set_thumb(lid, 999)
    assert await store.photo_file(lid, IMG_A) is False
    assert await store.set_thumb(lid, pid) == (IMG_A, 2)
    with pytest.raises(Conflict):
        await store.set_thumb(lid, pid)
    assert await store.photo_file(lid, IMG_A) is True
    assert await store.photo_file(other, IMG_A) is None
    assert await store.photo_file(lid, IMG_B) is None
    _, items, _, rev = await store.get_list(lid)
    assert items[0]["photo"]["thumb"] is True and rev == 2


async def test_add_photo_item_reuses_and_unorphans(store):
    lid, _ = await new_list(store)
    other, _ = await new_list(store)
    item, _, _ = await store.add_photo(lid, "Brot", "🍞", None, IMG_A, NOW, persist=True)
    pid = item["photo"]["id"]
    # text defaults to the label, emoji resolved again
    again, rev = await store.add_photo_item(lid, pid, None, "Ben", NOW + 1, resolve)
    assert (again["text"], again["emoji"], again["author"]) == ("Brot", "🍞", "Ben")
    assert again["photo"] == item["photo"] and again["id"] != item["id"] and rev == 2
    # explicit text wins; photo items are not unique
    third, _ = await store.add_photo_item(lid, pid, ("Vollkornbrot", None), None, NOW, resolve)
    assert third["text"] == "Vollkornbrot"
    # photo of another list / unknown photo
    with pytest.raises(NotFound, match="photo"):
        await store.add_photo_item(other, pid, None, None, NOW, resolve)
    with pytest.raises(NotFound, match="photo"):
        await store.add_photo_item(lid, 999, None, None, NOW, resolve)
    # un-orphan: delete the only item of an unremembered photo, re-add it
    tmp, _, _ = await store.add_photo(lid, "", None, None, IMG_B, NOW)
    await store.delete_item(lid, tmp["id"], NOW)
    assert (await photo_rows(store))[1][6] is not None
    back, _ = await store.add_photo_item(lid, tmp["photo"]["id"], ("", None), None, NOW, resolve)
    assert back["text"] == "" and back["emoji"] is None
    assert (await photo_rows(store))[1][6] is None
    # unremembered photo without text: "" (label is NULL)
    unlabeled, _ = await store.add_photo_item(lid, tmp["photo"]["id"], None, None, NOW, resolve)
    assert unlabeled["text"] == ""


async def test_delete_orphans_only_unused_unremembered_photos(store):
    lid, _ = await new_list(store)
    kept, _, _ = await store.add_photo(lid, "Brot", None, None, IMG_A, NOW, persist=True)
    loose, _, _ = await store.add_photo(lid, "", None, None, IMG_B, NOW)
    twin, _ = await store.add_photo_item(lid, loose["photo"]["id"], None, None, NOW, resolve)
    assert await store.delete_item(lid, kept["id"], NOW) == 4
    # remembered: stays
    assert (await photo_rows(store))[0][6] is None
    await store.delete_item(lid, loose["id"], NOW)
    # still used by twin
    assert (await photo_rows(store))[1][6] is None
    await store.update_item(lid, twin["id"], None, True)
    (text,), _, _ = await store.add_items(lid, [("Milch", None)], None, NOW)
    await store.update_item(lid, text["id"], None, True)
    assert await store.delete_done(lid, NOW) == (2, 9)
    rows = await photo_rows(store)
    assert rows[0][6] is None
    assert rows[1][6] == NOW


async def test_update_item_persist(store):
    lid, _ = await new_list(store)
    item, _, _ = await store.add_photo(lid, "", None, None, IMG_A, NOW)
    (text,), _, _ = await store.add_items(lid, [("Milch", None)], None, NOW)
    with pytest.raises(NotAPhoto):
        await store.update_item(lid, text["id"], None, None, persist=True)
    with pytest.raises(LabelRequired):
        await store.update_item(lid, item["id"], None, None, persist=True)
    with pytest.raises(LabelRequired):
        await store.update_item(lid, item["id"], ("", None), None, persist=True)
    # label = the text after this PATCH's change
    updated = await store.update_item(lid, item["id"], ("Lasagne", None), None, persist=True)
    assert updated["text"] == "Lasagne"
    _, _, photos, rev = await store.get_list(lid)
    assert [(p["id"], p["label"]) for p in photos] == [(item["photo"]["id"], "Lasagne")]
    assert rev == 3
    # already remembered: editing the item's text keeps the label
    await store.update_item(lid, item["id"], ("Omas Lasagne", None), None, persist=True)
    assert (await store.get_list(lid))[2][0]["label"] == "Lasagne"
    # forget via the item
    await store.update_item(lid, item["id"], None, None, persist=False)
    assert (await store.get_list(lid))[2] == []
    row = (await photo_rows(store))[0]
    assert row[4] is None and row[5] == 0 and row[6] is None  # used by the item: not orphaned
    # persist=False on an unremembered photo is fine
    await store.update_item(lid, item["id"], None, None, persist=False)


async def test_update_item_persist_limit(store):
    lid, _ = await new_list(store)
    await store.add_photo(lid, "Brot", None, None, IMG_A, NOW, persist=True)
    item, _, _ = await store.add_photo(lid, "Käse", None, None, IMG_B, NOW)
    rev = await store.revision(lid)
    with pytest.raises(PhotoLimit):
        await store.update_item(lid, item["id"], ("Bergkäse", None), None,
                                persist=True, max_persistent=1)
    # nothing changed
    assert await store.revision(lid) == rev
    assert (await store.get_list(lid))[1][1]["text"] == "Käse"
    await store.update_item(lid, item["id"], None, None, persist=True, max_persistent=2)
    assert len((await store.get_list(lid))[2]) == 2


async def test_rename_photo(store):
    lid, _ = await new_list(store)
    other, _ = await new_list(store)
    item, _, _ = await store.add_photo(lid, "Brot", "🍞", None, IMG_A, NOW, persist=True)
    pid = item["photo"]["id"]
    await store.add_photo_item(lid, pid, ("Anderer Text", None), None, NOW, resolve)
    (milch,), _, _ = await store.add_items(lid, [("Milch", "🥛")], None, NOW)
    photo, rev = await store.rename_photo(lid, pid, "Käse", "🧀")
    assert photo == {"id": pid, "name": IMG_A, "label": "🧀 Käse", "thumb": False, "created_at": NOW}
    assert rev == 4
    _, items, photos, _ = await store.get_list(lid)
    assert [(i["text"], i["emoji"]) for i in items] == [("Käse", "🧀"), ("Käse", "🧀"), ("Milch", "🥛")]
    assert photos == [photo]
    # renamed photo items do not collide with a text item of the same name
    await store.rename_photo(lid, pid, "Milch", "🥛")
    with pytest.raises(NotFound):
        await store.rename_photo(other, pid, "x", None)
    loose, _, _ = await store.add_photo(lid, "", None, None, IMG_B, NOW)
    with pytest.raises(NotFound):
        await store.rename_photo(lid, loose["photo"]["id"], "x", None)


async def test_forget_photo(store):
    lid, _ = await new_list(store)
    used, _, _ = await store.add_photo(lid, "Brot", None, None, IMG_A, NOW, persist=True)
    unused, _, _ = await store.add_photo(lid, "Käse", None, None, IMG_B, NOW, persist=True)
    await store.delete_item(lid, unused["id"], NOW)
    assert (await photo_rows(store))[1][6] is None  # remembered: not orphaned
    assert await store.forget_photo(lid, used["photo"]["id"], NOW) == 4
    assert await store.forget_photo(lid, unused["photo"]["id"], NOW) == 5
    rows = await photo_rows(store)
    assert [(r[4], r[5]) for r in rows] == [(None, 0), (None, 0)]
    assert rows[0][6] is None        # an item still uses it
    assert rows[1][6] is not None    # no item: orphaned
    assert (await store.get_list(lid))[2] == []
    with pytest.raises(NotFound):
        await store.forget_photo(lid, used["photo"]["id"], NOW)  # not remembered any more


async def test_delete_orphaned_photos(store):
    lid, _ = await new_list(store)
    item, _, _ = await store.add_photo(lid, "", None, None, IMG_A, NOW)
    await store.set_thumb(lid, item["photo"]["id"])
    await store.add_photo(lid, "", None, None, IMG_B, NOW)
    await store.delete_item(lid, item["id"], NOW)
    (_, _, _, _, _, _, orphaned_at), _ = await photo_rows(store)
    rev = await store.revision(lid)
    assert await store.delete_orphaned_photos(orphaned_at) == []
    assert await store.delete_orphaned_photos(orphaned_at + 1) == [(lid, IMG_A)]
    assert [r[2] for r in await photo_rows(store)] == [IMG_B]
    # invisible to clients: no revision bump
    assert await store.revision(lid) == rev


async def test_list_delete_cascades_photos(store):
    lid, _ = await new_list(store, now=NOW - 31 * DAY)
    await store.add_photo(lid, "Brot", None, None, IMG_A, NOW, persist=True)
    loose, _, _ = await store.add_photo(lid, "", None, None, IMG_B, NOW)
    await store.delete_item(lid, loose["id"], NOW)
    conn = sqlite3.connect(store.db_path)
    try:
        conn.execute("UPDATE lists SET last_access_at=?", (NOW - 91 * DAY,))
        conn.commit()
    finally:
        conn.close()
    assert await store.delete_expired(NOW, 30, 90) == [lid]
    assert await photo_rows(store) == []


async def test_invalid_image_name_rejected(store):
    lid, _ = await new_list(store)
    for bad in ("../x.jpg", "A" * 32 + ".jpg", "a" * 31 + ".jpg", "a" * 32 + ".png",
                "a" * 32 + ".thumb.jpg"):
        with pytest.raises(ValueError):
            store.image_path(lid, bad)
        with pytest.raises(ValueError):
            store.thumb_path(lid, bad)
        with pytest.raises(ValueError):
            await store.add_photo(lid, "", None, None, bad, NOW)
        assert await store.photo_file(lid, bad) is None


async def test_remove_photo_files(store):
    lid, _ = await new_list(store)
    path, thumb = store.image_path(lid, IMG_A), store.thumb_path(lid, IMG_A)
    path.parent.mkdir(parents=True)
    path.write_bytes(b"\xff\xd8\xff")
    thumb.write_bytes(b"\xff\xd8\xff")
    store.remove_photo_files([(lid, IMG_A), (lid, IMG_B), (lid, "../../etc/passwd")])
    assert not path.exists() and not thumb.exists()


# --- isolation ------------------------------------------------------------


async def test_list_isolation(store):
    a, _ = await new_list(store, "A")
    b, _ = await new_list(store, "B")
    (item,), _, _ = await store.add_items(a, [("Milch", None)], None, NOW)
    photo, _, _ = await store.add_photo(a, "Brot", None, None, IMG_A, NOW, persist=True)
    pid = photo["photo"]["id"]
    # invisible via B
    assert (await store.get_list(b))[1:3] == ([], [])
    for call in (store.rename_photo(b, pid, "x", None), store.forget_photo(b, pid, NOW),
                 store.set_thumb(b, pid)):
        with pytest.raises(NotFound):
            await call
    with pytest.raises(NotFound):
        await store.update_item(b, photo["id"], None, None, persist=False)
    assert await store.photo_file(b, IMG_A) is None
    # not modifiable / deletable via B
    with pytest.raises(NotFound):
        await store.update_item(b, item["id"], ("Käse", None), None)
    with pytest.raises(NotFound):
        await store.update_item(b, item["id"], None, True)
    with pytest.raises(NotFound):
        await store.delete_item(b, item["id"], NOW)
    await store.update_item(a, item["id"], None, True)
    assert await store.delete_done(b, NOW) == (0, 0)
    # images live in per-list directories
    assert store.image_path(a, IMG_A) != store.image_path(b, IMG_A)
    # A untouched, revisions per list
    assert await texts(store, a) == [("Milch", True), ("Brot", False)]
    assert await store.revision(a) == 3
    assert await store.revision(b) == 0


# --- cleanup --------------------------------------------------------------


async def test_delete_expired_rules(store):
    async def setup():
        empty_old, _ = await new_list(store, now=NOW - 31 * DAY)
        empty_new, _ = await new_list(store, now=NOW - 29 * DAY)
        full_old, _ = await new_list(store, now=NOW - 91 * DAY)
        full_mid, _ = await new_list(store, now=NOW - 60 * DAY)
        done_only, _ = await new_list(store, now=NOW - 60 * DAY)
        await store.add_items(full_old, [("A", None)], None, NOW)
        await store.add_items(full_mid, [("A", None)], None, NOW)
        (d,), _, _ = await store.add_items(done_only, [("A", None)], None, NOW)
        await store.update_item(done_only, d["id"], None, True)
        return empty_old, empty_new, full_old, full_mid, done_only

    empty_old, empty_new, full_old, full_mid, done_only = await setup()
    # 0 disables a rule
    assert await store.delete_expired(NOW, 0, 0) == []
    assert await store.delete_expired(NOW, 0, 90) == [full_old]
    assert await store.delete_expired(NOW, 30, 0) == [empty_old]
    # done items count as items: done_only only expires via the idle rule
    assert await store.delete_expired(NOW, 1, 0) == [empty_new]
    assert await store.delete_expired(NOW, 0, 59) == [full_mid, done_only]
    assert await store.delete_expired(NOW, 1, 1) == []

    empty_old, empty_new, full_old, full_mid, done_only = await setup()
    assert await store.delete_expired(NOW, 30, 90) == [empty_old, full_old]
    for gone in (empty_old, full_old):
        assert await store.revision(gone) is None
    for kept in (empty_new, full_mid, done_only):
        assert await store.revision(kept) is not None
    # items went with the lists (cascade)
    conn = sqlite3.connect(store.db_path)
    try:
        assert conn.execute("SELECT count(*) FROM items").fetchone() == (2,)
    finally:
        conn.close()


async def test_delete_expired_rechecks_inside_transaction(store):
    # An access right before the delete keeps the list: the rules are
    # evaluated by the DELETE itself, not by an earlier SELECT.
    lid, _ = await new_list(store, now=NOW - 31 * DAY)
    await store.touch(lid, NOW)
    assert await store.delete_expired(NOW, 30, 90) == []


async def test_remove_list_dirs(store):
    a, _ = await new_list(store)
    b, _ = await new_list(store)
    pa, pb = store.image_path(a, IMG_A), store.image_path(b, IMG_B)
    for p in (pa, pb):
        p.parent.mkdir(parents=True)
        p.write_bytes(b"x")
    store.remove_list_dirs([a, 999])  # missing dir: no error
    assert not pa.parent.exists()
    assert pb.exists()


async def test_duplicates_casefold_beyond_ascii(store):
    # SQL lower() is ASCII-only in SQLite; the key is computed in Python.
    lid, _ = await new_list(store)
    created, skipped, _ = await store.add_items(
        lid, [("Käse", None), ("KÄSE", None), ("käse", None), ("Äpfel", None)], None, NOW
    )
    assert [c["text"] for c in created] == ["Käse", "Äpfel"]
    assert skipped == 2
    # revive a done item across umlaut case
    await store.update_item(lid, created[1]["id"], None, True)
    revived, skipped, _ = await store.add_items(lid, [("ÄPFEL", None)], None, NOW)
    assert skipped == 0 and revived[0]["id"] == created[1]["id"]
    # rename onto an existing text in other case = conflict
    with pytest.raises(Conflict):
        await store.update_item(lid, created[1]["id"], ("KÄSE", None), None)
    # photo captions are not unique
    await store.add_photo(lid, "Käse", None, None, IMG_A, NOW)
    await store.add_photo(lid, "KÄSE", None, None, IMG_B, NOW)


async def test_concurrent_adds_same_text_one_wins(store):
    import asyncio

    lid, _ = await new_list(store)
    results = await asyncio.gather(
        *(store.add_items(lid, [("Milch", None)], None, NOW) for _ in range(8))
    )
    assert sum(len(c) for c, _, _ in results) == 1
    assert sum(s for _, s, _ in results) == 7
    # distinct revisions for distinct writes, final one matches the list
    assert await store.revision(lid) == 1


async def test_ids_never_reused(store):
    # A reused list id would inherit rate-limit buckets, long-poll waiters
    # and the image directory of a deleted list; a reused item id could
    # make a stale client patch a different item.
    old, _ = await new_list(store, now=NOW - 31 * DAY)
    (item,), _, _ = await store.add_items(old, [("Milch", None)], None, NOW)
    await store.delete_item(old, item["id"], NOW)
    assert await store.delete_expired(NOW, 30, 90) == [old]
    new, _ = await new_list(store)
    assert new > old
    (again,), _, _ = await store.add_items(new, [("Milch", None)], None, NOW)
    assert again["id"] > item["id"]


async def test_set_thumb_refuses_orphaned_photos(store):
    lid, _ = await new_list(store)
    item, _, _ = await store.add_photo(lid, "", None, None, IMG_A, NOW)
    await store.delete_item(lid, item["id"], NOW)
    rev = await store.revision(lid)
    with pytest.raises(NotFound, match="photo"):
        await store.set_thumb(lid, item["photo"]["id"])
    assert await store.photo_file(lid, IMG_A) is False
    assert await store.revision(lid) == rev


async def test_set_thumb_places_the_file_inside_the_transaction(store):
    lid, _ = await new_list(store)
    item, _, _ = await store.add_photo(lid, "", None, None, IMG_A, NOW)
    pid = item["photo"]["id"]
    placed = []

    def broken(name):
        raise OSError("disk full")

    with pytest.raises(OSError):
        await store.set_thumb(lid, pid, place=broken)
    # rolled back: no thumbnail recorded, no bump, a retry is not a 409
    assert await store.photo_file(lid, IMG_A) is False
    assert await store.revision(lid) == 1
    assert await store.set_thumb(lid, pid, place=placed.append) == (IMG_A, 2)
    assert placed == [IMG_A]
    assert await store.photo_file(lid, IMG_A) is True


async def test_label_keeps_the_emoji_for_reuse(store):
    lid, _ = await new_list(store)
    # typed custom emoji: resolve("🦄 Käse") = ("Käse", "🦄")
    item, _, _ = await store.add_photo(lid, "Käse", "🦄", None, IMG_A, NOW, persist=True)
    assert (await store.get_list(lid))[2][0]["label"] == "🦄 Käse"
    again, _ = await store.add_photo_item(lid, item["photo"]["id"], None, None, NOW, resolve)
    assert (again["text"], again["emoji"]) == ("Käse", "🦄")
    # remembered via PATCH: label from the item's emoji + (new) text
    other, _, _ = await store.add_photo(lid, "", None, None, IMG_B, NOW)
    await store.update_item(lid, other["id"], resolve("🦄 Gouda"), None, persist=True)
    labels = [p["label"] for p in (await store.get_list(lid))[2]]
    assert labels == ["🦄 Gouda", "🦄 Käse"]
    # without an emoji the label is the text
    img_c = "c" * 32 + ".jpg"
    await store.add_photo(lid, "Xyzzy", None, None, img_c, NOW + 1, persist=True)
    assert (await store.get_list(lid))[2][0]["label"] == "Xyzzy"


@pytest.mark.skipif(os.getuid() == 0, reason="root can write anywhere")
async def test_init_names_an_unwritable_data_directory(tmp_path):
    data = tmp_path / "data"
    data.mkdir(mode=0o500)
    try:
        with pytest.raises(RuntimeError, match="not writable.*chown"):
            await Store(data / "db.sqlite", data / "images").init()
    finally:
        data.chmod(0o700)


FIXED = datetime(2026, 10, 22, 12, 0, 0, tzinfo=timezone.utc)


async def old_store(tmp_path, monkeypatch):
    """A database at schema 1 with one list, then the full migration list."""
    monkeypatch.setattr(schema_module, "MIGRATIONS", MIGRATIONS[:1])
    s = Store(tmp_path / "test.db", tmp_path / "images")
    await s.init()
    await s.create_list("k", "Food", 1)
    monkeypatch.setattr(schema_module, "MIGRATIONS", MIGRATIONS)
    s = Store(tmp_path / "test.db", tmp_path / "images")
    s.clock = lambda: FIXED
    return s


async def test_backup_before_migration(tmp_path, monkeypatch):
    s = await old_store(tmp_path, monkeypatch)
    await s.init()
    backup = tmp_path / "test.schema1-20261022T120000Z.db"
    con = sqlite3.connect(backup)
    try:
        assert con.execute("SELECT version FROM schema_version").fetchone() == (1,)
        assert con.execute("SELECT name FROM lists").fetchall() == [("Food",)]
    finally:
        con.close()
    con = sqlite3.connect(tmp_path / "test.db")
    try:
        assert con.execute("SELECT version FROM schema_version").fetchone() == (len(MIGRATIONS),)
    finally:
        con.close()
    # Already current: no further copy.
    await Store(tmp_path / "test.db", tmp_path / "images").init()
    assert [p.name for p in tmp_path.glob("test.schema*.db")] == [backup.name]


async def test_fresh_database_gets_no_backup(store, tmp_path):
    assert list(tmp_path.glob("*.schema*.db")) == []


async def test_existing_backup_file_stops_start_without_migrating(tmp_path, monkeypatch):
    s = await old_store(tmp_path, monkeypatch)
    (tmp_path / "test.schema1-20261022T120000Z.db").write_bytes(b"keep")
    with pytest.raises(RuntimeError, match="backup"):
        await s.init()
    assert (tmp_path / "test.schema1-20261022T120000Z.db").read_bytes() == b"keep"
    con = sqlite3.connect(tmp_path / "test.db")
    try:
        assert con.execute("SELECT version FROM schema_version").fetchone() == (1,)
    finally:
        con.close()


async def test_schema_version_error_stops_start_without_migrating(tmp_path, monkeypatch):
    s = await old_store(tmp_path, monkeypatch)
    execute = aiosqlite.Connection.execute
    calls = []

    def locked(self, sql, *args, **kwargs):
        # Only the first read fails, so a swallowed error would go on migrating.
        if sql == "SELECT version FROM schema_version" and not calls:
            calls.append(sql)
            raise sqlite3.OperationalError("database is locked")
        return execute(self, sql, *args, **kwargs)

    monkeypatch.setattr(aiosqlite.Connection, "execute", locked)
    with pytest.raises(sqlite3.OperationalError, match="database is locked"):
        await s.init()
    monkeypatch.setattr(aiosqlite.Connection, "execute", execute)
    assert list(tmp_path.glob("test.schema*.db")) == []
    con = sqlite3.connect(tmp_path / "test.db")
    try:
        assert con.execute("SELECT version FROM schema_version").fetchone() == (1,)
    finally:
        con.close()

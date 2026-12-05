"""HTTP layer: the whole app in-process via httpx's ASGI transport."""

import asyncio
import json
import re
import time
from contextlib import asynccontextmanager

import aiosqlite
import httpx
import pytest

from app import cleanup, codes
from app.config import ConfigError
from app.main import create_app
from app.privacy import Privacy
from app.store import DAY

pytestmark = pytest.mark.anyio

HEADER = "X-ShoppingList-List"
CODE_RE = re.compile(r"^(?:[0-9a-hjkmnp-tv-z]{4}-){6}[0-9a-hjkmnp-tv-z]{2}$")
JPEG = b"\xff\xd8\xff\xe0" + b"\0" * 100


@asynccontextmanager
async def client_for(settings):
    app = create_app(settings)
    # ASGITransport does not run the lifespan; the app needs it (DB init).
    async with app.router.lifespan_context(app):
        transport = httpx.ASGITransport(app=app)
        async with httpx.AsyncClient(transport=transport, base_url="http://test") as client:
            client.app = app
            yield client


@pytest.fixture
async def client(make_settings):
    async with client_for(make_settings(long_poll_seconds=5)) as c:
        yield c


async def new_list(client, name="Familie", prefix=""):
    r = await client.post(f"{prefix}/lists", json={"name": name})
    assert r.status_code == 201, r.text
    return r.json()["code"]


def h(code):
    return {HEADER: code}


# --- basics ---------------------------------------------------------------


async def test_healthz(client):
    r = await client.get("/healthz")
    assert r.json() == {"ok": True}


async def test_info_defaults(client):
    r = await client.get("/info")
    body = r.json()
    assert set(body) == {"version", "api_url", "share_url", "privacy", "words_hash"}
    assert isinstance(body["version"], str) and body["version"]
    assert body["api_url"] is None and body["share_url"] is None
    assert body["privacy"] == {"hash": Privacy.load(client.app.state.ctx.settings).hash}


async def test_info_urls_and_privacy_off(make_settings):
    settings = make_settings({
        "SHOPPINGLIST_API_URL": "https://api.example.org/",
        "SHOPPINGLIST_SHARE_URL": "https://share.example.org",
        "SHOPPINGLIST_PRIVACY": "off",
    })
    async with client_for(settings) as c:
        body = (await c.get("/info")).json()
        assert body["api_url"] == "https://api.example.org"
        assert body["share_url"] == "https://share.example.org"
        assert body["privacy"] is None
        assert (await c.get("/privacy")).status_code == 404


async def test_words_for_autocompletion(client):
    body = (await client.get("/words")).json()
    assert body["hash"] == (await client.get("/info")).json()["words_hash"]
    words = {w["word"]: w["emoji"] for w in body["words"]}
    assert words["Tomaten"] == "🍅"
    assert words["Passierte Tomaten"] == "🍅"
    assert words["Tomato paste"] == "🥫"
    assert words["Whisky"] == "🥃"
    # One entry per word, whatever the table.
    assert len(words) == len(body["words"]) == len({w.casefold() for w in words})


async def test_no_openapi_docs(client):
    # Swagger UI loads from a CDN - nothing that leaks visitors' IPs.
    for path in ("/docs", "/redoc", "/openapi.json"):
        assert (await client.get(path)).status_code == 404


# --- privacy --------------------------------------------------------------


async def test_privacy_text(client):
    r = await client.get("/privacy", params={"lang": "de"})
    assert r.status_code == 200
    assert r.headers["content-type"] == "text/markdown; charset=utf-8"
    assert "Jane Doe" in r.text and "{{" not in r.text
    assert "Datenschutz" in r.text
    en = await client.get("/privacy", params={"lang": "en"})
    assert "Privacy" in en.text
    by_header = await client.get("/privacy", headers={"Accept-Language": "de-DE,de;q=0.9"})
    assert by_header.text == r.text


def test_unknown_placeholder_stops_app(make_settings, tmp_path):
    f = tmp_path / "p.md"
    f.write_text("{{NOPE}}", encoding="utf-8")
    with pytest.raises(ConfigError, match="NOPE"):
        create_app(make_settings({"SHOPPINGLIST_PRIVACY_FILE": str(f)}))


# --- lists ----------------------------------------------------------------


async def test_create_list(client):
    r = await client.post("/lists", json={"name": "  Familie   Müller "})
    assert r.status_code == 201
    body = r.json()
    assert CODE_RE.match(body["code"])
    assert body["name"] == "Familie Müller"
    r = await client.get("/list", headers=h(body["code"]))
    assert r.json() == {"name": "Familie Müller", "items": [], "photos": [], "revision": 0}


@pytest.mark.parametrize("name", ["", "   ", "x" * 61])
async def test_create_list_bad_name(client, name):
    r = await client.post("/lists", json={"name": name})
    assert r.status_code == 400


async def test_code_accepted_in_any_form(client):
    code = await new_list(client)
    norm = codes.normalize(code)
    for form in (code.upper(), norm, " ".join(code.split("-")), norm.replace("0", "o")):
        r = await client.get("/list", headers=h(form))
        assert r.status_code == 200, form


@pytest.mark.parametrize("headers", [
    {},
    {HEADER: ""},
    {HEADER: "not-a-code"},
    {HEADER: codes.generate()},  # valid form, unknown list
])
async def test_list_not_found(client, headers):
    r = await client.get("/list", headers=headers)
    assert r.status_code == 404
    assert r.json() == {"detail": "list_not_found"}
    r = await client.post("/items", json={"text": "Milch"}, headers=headers)
    assert r.json() == {"detail": "list_not_found"}


async def test_rename_bumps_revision(client):
    code = await new_list(client)
    r = await client.patch("/list", json={"name": " Urlaub "}, headers=h(code))
    assert r.json() == {"name": "Urlaub", "revision": 1}
    body = (await client.get("/list", headers=h(code))).json()
    assert body["name"] == "Urlaub" and body["revision"] == 1
    r = await client.patch("/list", json={"name": ""}, headers=h(code))
    assert r.status_code == 400


async def test_delete_list_removes_it_for_everyone(client):
    code = await new_list(client)
    other = await new_list(client)
    await client.post("/items", json={"text": "Milch"}, headers=h(code))
    r = await client.delete("/list", headers=h(code))
    assert r.status_code == 200 and r.json() == {"ok": True}
    assert (await client.get("/list", headers=h(code))).status_code == 404
    assert (await client.delete("/list", headers=h(code))).status_code == 404
    # Other lists are untouched.
    assert (await client.get("/list", headers=h(other))).status_code == 200


async def test_access_is_recorded(client):
    code = await new_list(client)
    db = client.app.state.ctx.settings.db_path
    # Yield while SQLite waits so the background cleanup can release its lock.
    async with aiosqlite.connect(db) as conn:
        await conn.execute("UPDATE lists SET last_access_at = 0")
        await conn.commit()
    await client.get("/list", headers=h(code))
    async with aiosqlite.connect(db) as conn:
        cursor = await conn.execute("SELECT last_access_at FROM lists")
        (last,) = await cursor.fetchone()
    assert abs(last - time.time()) < 10


# --- items ----------------------------------------------------------------


async def test_add_bulk_duplicates_and_limits(client):
    code = await new_list(client)
    r = await client.post("/items", json={"text": "Tomaten, Käse;\nMilch", "author": "  Anna  "},
                          headers=h(code))
    body = r.json()
    assert [(i["text"], i["emoji"], i["author"]) for i in body["created"]] == [
        ("Tomaten", "🍅", "Anna"), ("Käse", "🧀", "Anna"), ("Milch", "🥛", "Anna"),
    ]
    assert body["skipped"] == 0 and body["revision"] == 1
    r = await client.post("/items", json={"text": "KÄSE, 🍕 Pizza"}, headers=h(code))
    body = r.json()
    assert body["skipped"] == 1
    assert [(i["text"], i["emoji"], i["author"]) for i in body["created"]] == [("Pizza", "🍕", None)]
    assert (await client.post("/items", json={"text": " , ;"}, headers=h(code))).status_code == 400
    r = await client.post("/items", json={"text": "x" * 201}, headers=h(code))
    assert r.status_code == 400
    r = await client.post("/items", json={"text": "Brot", "author": "a" * 50}, headers=h(code))
    assert r.json()["created"][0]["author"] == "a" * 40
    items = (await client.get("/list", headers=h(code))).json()["items"]
    assert [i["text"] for i in items] == ["Tomaten", "Käse", "Milch", "Pizza", "Brot"]
    assert set(items[0]) == {"id", "text", "emoji", "created_at", "author", "done", "photo"}
    assert items[0]["photo"] is None


async def test_patch_delete_clear(client):
    code = await new_list(client)
    created = (await client.post("/items", json={"text": "Tomaten, Milch"}, headers=h(code))).json()["created"]
    tom, milk = created
    r = await client.patch(f"/items/{tom['id']}", json={"text": "Gurken"}, headers=h(code))
    assert r.json()["text"] == "Gurken" and r.json()["emoji"] == "🥒"
    r = await client.patch(f"/items/{tom['id']}", json={"done": True}, headers=h(code))
    assert r.json()["done"] is True
    r = await client.patch(f"/items/{milk['id']}", json={"text": "GURKEN"}, headers=h(code))
    assert r.status_code == 409
    r = await client.patch(f"/items/{milk['id']}", json={}, headers=h(code))
    assert r.status_code == 400
    r = await client.patch(f"/items/{milk['id']}", json={"text": "  "}, headers=h(code))
    assert r.status_code == 400
    r = await client.patch("/items/99999", json={"done": True}, headers=h(code))
    assert r.status_code == 404 and r.json()["detail"] == "item not found"
    assert (await client.delete("/items", headers=h(code))).status_code == 400
    r = await client.delete("/items", params={"done": "true"}, headers=h(code))
    assert r.json()["removed"] == 1
    r = await client.delete(f"/items/{milk['id']}", headers=h(code))
    assert r.json()["ok"] is True
    assert (await client.delete(f"/items/{milk['id']}", headers=h(code))).status_code == 404
    body = (await client.get("/list", headers=h(code))).json()
    assert body["items"] == [] and body["revision"] == r.json()["revision"]


async def test_photos(client):
    code = await new_list(client)
    r = await client.post("/photos", params={"text": "Lasagne", "author": "Ben"},
                          content=JPEG, headers={**h(code), "Content-Type": "image/jpeg"})
    assert r.status_code == 200, r.text
    body = r.json()
    assert body["skipped"] == 0 and body["photo_limit_reached"] is False
    item = body["created"][0]
    assert item["text"] == "Lasagne" and item["author"] == "Ben"
    assert item["photo"] == {"id": item["photo"]["id"], "name": item["photo"]["name"], "thumb": False}
    name = item["photo"]["name"]
    r = await client.get(f"/images/{name}", headers=h(code))
    assert r.content == JPEG
    assert r.headers["cache-control"] == "no-store"
    # not remembered: not in the library
    assert (await client.get("/list", headers=h(code))).json()["photos"] == []
    assert (await client.get("/images/../../etc/passwd", headers=h(code))).status_code == 404
    assert (await client.get("/images/" + "0" * 32 + ".jpg", headers=h(code))).status_code == 404
    r = await client.post("/photos", content=b"GIF89a", headers=h(code))
    assert r.status_code == 415
    r = await client.post("/photos", content=JPEG + b"\0" * (10 * 1024 * 1024), headers=h(code))
    assert r.status_code == 413
    store = client.app.state.ctx.store
    list_id = (await store.find_list(codes.hash_code(codes.normalize(code)))).id
    path = store.image_path(list_id, name)
    assert path.is_file()
    # deleting the item only orphans the photo; cleanup removes it later
    await client.delete(f"/items/{item['id']}", headers=h(code))
    assert path.is_file()


async def test_list_isolation(client):
    a, b = await new_list(client, "A"), await new_list(client, "B")
    (item,) = (await client.post("/items", json={"text": "Milch"}, headers=h(a))).json()["created"]
    photo = (await client.post("/photos", content=JPEG, headers=h(a))).json()["created"][0]
    assert (await client.get("/list", headers=h(b))).json()["items"] == []
    for method, path, kw in (
        ("PATCH", f"/items/{item['id']}", {"json": {"done": True}}),
        ("DELETE", f"/items/{item['id']}", {}),
        ("GET", f"/images/{photo['photo']['name']}", {}),
    ):
        r = await client.request(method, path, headers=h(b), **kw)
        assert r.status_code == 404, (method, path)
    # B clearing its done items does not touch A
    await client.patch(f"/items/{item['id']}", json={"done": True}, headers=h(a))
    assert (await client.delete("/items", params={"done": "true"}, headers=h(b))).json()["removed"] == 0
    assert len((await client.get("/list", headers=h(a))).json()["items"]) == 2
    # the same text is fine in another list
    r = await client.post("/items", json={"text": "Milch"}, headers=h(b))
    assert len(r.json()["created"]) == 1


# --- photo library ----------------------------------------------------------

THUMB = b"\xff\xd8\xff\xdb" + b"\1" * 50


async def upload(client, code, text="", persist=None, **params):
    if persist is not None:
        params["persist"] = "true" if persist else "false"
    r = await client.post("/photos", params={"text": text, **params}, content=JPEG,
                          headers={**h(code), "Content-Type": "image/jpeg"})
    assert r.status_code == 200, r.text
    return r.json()


async def get_list(client, code):
    return (await client.get("/list", headers=h(code))).json()


def list_id_of(client, code):
    async def run():
        return (await client.app.state.ctx.store.find_list(codes.hash_code(codes.normalize(code)))).id
    return run()


async def test_upload_persist_and_limit(make_settings):
    async with client_for(make_settings({"SHOPPINGLIST_MAX_PERSISTENT_PHOTOS": "1"})) as c:
        code = await new_list(c)
        r = await c.post("/photos", params={"text": "  ", "persist": "true"}, content=JPEG,
                         headers=h(code))
        assert r.status_code == 400 and r.json()["detail"] == "text required to remember a photo"
        body = await upload(c, code, " 🍕  Pizza ", persist=True, author="Anna")
        assert body["photo_limit_reached"] is False
        item = body["created"][0]
        assert (item["text"], item["emoji"]) == ("Pizza", "🍕")
        data = await get_list(c, code)
        assert data["photos"] == [{
            "id": item["photo"]["id"], "name": item["photo"]["name"], "label": "🍕 Pizza",
            "thumb": False, "created_at": item["created_at"],
        }]
        # over the limit: created, not remembered, flagged
        body = await upload(c, code, "Lasagne", persist=True)
        assert body["photo_limit_reached"] is True and len(body["created"]) == 1
        assert body["revision"] == 2
        data = await get_list(c, code)
        assert [p["label"] for p in data["photos"]] == ["🍕 Pizza"]
        assert [i["text"] for i in data["items"]] == ["Pizza", "Lasagne"]
        # persist=false is the default behaviour
        assert (await upload(c, code, "", persist=False))["photo_limit_reached"] is False


async def test_thumbnail(client):
    code = await new_list(client)
    item = (await upload(client, code, "Brot"))["created"][0]
    pid, name = item["photo"]["id"], item["photo"]["name"]
    # no thumbnail yet: size=thumb serves the full image, not cached for good
    r = await client.get(f"/images/{name}", params={"size": "thumb"}, headers=h(code))
    assert r.content == JPEG and "immutable" not in r.headers["cache-control"]
    r = await client.put(f"/photos/{pid}/thumb", content=b"GIF89a", headers=h(code))
    assert r.status_code == 415
    r = await client.put(f"/photos/{pid}/thumb", content=THUMB + b"\0" * (200 * 1024),
                         headers=h(code))
    assert r.status_code == 413
    r = await client.put("/photos/99999/thumb", content=THUMB, headers=h(code))
    assert r.status_code == 404 and r.json()["detail"] == "photo not found"
    r = await client.put(f"/photos/{pid}/thumb", content=THUMB,
                         headers={**h(code), "Content-Type": "image/jpeg"})
    assert r.status_code == 200 and r.json() == {"ok": True, "revision": 2}
    r = await client.put(f"/photos/{pid}/thumb", content=THUMB, headers=h(code))
    assert r.status_code == 409
    r = await client.get(f"/images/{name}", params={"size": "thumb"}, headers=h(code))
    assert r.content == THUMB and r.headers["cache-control"] == "no-store"
    assert (await client.get(f"/images/{name}", headers=h(code))).content == JPEG
    r = await client.get(f"/images/{name}", params={"size": "huge"}, headers=h(code))
    assert r.status_code == 400
    assert (await get_list(client, code))["items"][0]["photo"]["thumb"] is True
    # the thumbnail file itself is not addressable by name
    thumb_name = name.replace(".jpg", ".thumb.jpg")
    assert (await client.get(f"/images/{thumb_name}", headers=h(code))).status_code == 404
    # no temp files left behind
    lid = await list_id_of(client, code)
    files = sorted(p.name for p in client.app.state.ctx.store.image_path(lid, name).parent.iterdir())
    assert files == sorted([name, thumb_name])


async def test_add_item_with_photo_id(client):
    a, b = await new_list(client, "A"), await new_list(client, "B")
    item = (await upload(client, a, "Brot", persist=True))["created"][0]
    pid = item["photo"]["id"]
    r = await client.post("/items", json={"photo_id": pid, "author": "Ben"}, headers=h(a))
    body = r.json()
    assert r.status_code == 200 and body["skipped"] == 0 and body["revision"] == 2
    (again,) = body["created"]
    assert (again["text"], again["emoji"], again["author"]) == ("Brot", "🍞", "Ben")
    assert again["photo"] == item["photo"]
    # exactly one item, no bulk split, duplicates allowed
    r = await client.post("/items", json={"photo_id": pid, "text": "Brot, Käse"}, headers=h(a))
    assert [i["text"] for i in r.json()["created"]] == ["Brot, Käse"]
    r = await client.post("/items", json={"photo_id": pid, "text": "x" * 201}, headers=h(a))
    assert r.status_code == 400
    # photo of another list
    r = await client.post("/items", json={"photo_id": pid}, headers=h(b))
    assert r.status_code == 404 and r.json()["detail"] == "photo not found"
    # without photo_id text is required
    assert (await client.post("/items", json={}, headers=h(a))).status_code == 400


async def test_undo_unorphans_the_photo(client):
    code = await new_list(client)
    ctx = client.app.state.ctx
    item = (await upload(client, code, "Lasagne"))["created"][0]
    await client.delete(f"/items/{item['id']}", headers=h(code))
    r = await client.post("/items", json={"photo_id": item["photo"]["id"], "text": "Lasagne"},
                          headers=h(code))
    assert r.status_code == 200
    # un-orphaned: cleanup far in the future keeps it
    await cleanup.run_once(ctx.store, ctx.notifier, ctx.settings, int(time.time()) + DAY)
    lid = await list_id_of(client, code)
    assert ctx.store.image_path(lid, item["photo"]["name"]).is_file()
    # delete again, cleanup after the grace time: gone, undo fails
    (readded,) = r.json()["created"]
    await client.delete(f"/items/{readded['id']}", headers=h(code))
    await cleanup.run_once(ctx.store, ctx.notifier, ctx.settings, int(time.time()) + 61 * 60)
    assert not ctx.store.image_path(lid, item["photo"]["name"]).exists()
    r = await client.post("/items", json={"photo_id": item["photo"]["id"]}, headers=h(code))
    assert r.status_code == 404 and r.json()["detail"] == "photo not found"
    r = await client.get(f"/images/{item['photo']['name']}", headers=h(code))
    assert r.status_code == 404


async def test_clear_done_orphans_and_cleanup_removes_files(client):
    code = await new_list(client)
    ctx = client.app.state.ctx
    loose = (await upload(client, code, ""))["created"][0]
    kept = (await upload(client, code, "Brot", persist=True))["created"][0]
    await client.put(f"/photos/{loose['photo']['id']}/thumb", content=THUMB, headers=h(code))
    for item in (loose, kept):
        await client.patch(f"/items/{item['id']}", json={"done": True}, headers=h(code))
    r = await client.delete("/items", params={"done": "true"}, headers=h(code))
    assert r.json()["removed"] == 2
    lid = await list_id_of(client, code)
    full = ctx.store.image_path(lid, loose["photo"]["name"])
    thumb = ctx.store.thumb_path(lid, loose["photo"]["name"])
    assert full.is_file() and thumb.is_file()
    await cleanup.run_once(ctx.store, ctx.notifier, ctx.settings, int(time.time()) + 59 * 60)
    assert full.is_file()
    await cleanup.run_once(ctx.store, ctx.notifier, ctx.settings, int(time.time()) + 61 * 60)
    assert not full.exists() and not thumb.exists()
    # remembered photo stays in the library without items
    data = await get_list(client, code)
    assert data["items"] == [] and [p["label"] for p in data["photos"]] == ["🍞 Brot"]
    assert ctx.store.image_path(lid, kept["photo"]["name"]).is_file()


async def test_patch_item_persist(make_settings):
    async with client_for(make_settings({"SHOPPINGLIST_MAX_PERSISTENT_PHOTOS": "1"})) as c:
        code = await new_list(c)
        photo = (await upload(c, code, ""))["created"][0]
        other = (await upload(c, code, "Käse"))["created"][0]
        (text,) = (await c.post("/items", json={"text": "Milch"}, headers=h(code))).json()["created"]
        r = await c.patch(f"/items/{text['id']}", json={"persist": True}, headers=h(code))
        assert r.status_code == 400
        r = await c.patch(f"/items/{photo['id']}", json={"persist": True}, headers=h(code))
        assert r.status_code == 400 and r.json()["detail"] == "text required to remember a photo"
        r = await c.patch(f"/items/{photo['id']}", json={"text": "🍝 Lasagne", "persist": True},
                          headers=h(code))
        assert r.status_code == 200 and (r.json()["text"], r.json()["emoji"]) == ("Lasagne", "🍝")
        data = await get_list(c, code)
        assert [(p["id"], p["label"]) for p in data["photos"]] == [(photo["photo"]["id"], "🍝 Lasagne")]
        rev = data["revision"]
        r = await c.patch(f"/items/{other['id']}", json={"persist": True}, headers=h(code))
        assert r.status_code == 409 and r.json()["detail"] == "photo_limit"
        assert (await get_list(c, code))["revision"] == rev
        r = await c.patch(f"/items/{photo['id']}", json={"persist": False}, headers=h(code))
        assert r.status_code == 200
        assert (await get_list(c, code))["photos"] == []
        r = await c.patch(f"/items/{other['id']}", json={"persist": True}, headers=h(code))
        assert r.status_code == 200


async def test_rename_photo(client):
    code = await new_list(client)
    item = (await upload(client, code, "Brot", persist=True))["created"][0]
    pid = item["photo"]["id"]
    await client.post("/items", json={"photo_id": pid, "text": "Brot vom Bäcker"}, headers=h(code))
    loose = (await upload(client, code, ""))["created"][0]
    for label in ("", "   ", "x" * 201):
        r = await client.patch(f"/photos/{pid}", json={"label": label}, headers=h(code))
        assert r.status_code == 400, label
    r = await client.patch(f"/photos/{pid}", json={"label": "  Käse  "}, headers=h(code))
    assert r.status_code == 200
    body = r.json()
    assert body["photo"] == {"id": pid, "name": item["photo"]["name"], "label": "🧀 Käse",
                             "thumb": False, "created_at": item["created_at"]}
    data = await get_list(client, code)
    assert body["revision"] == data["revision"]
    assert [(i["text"], i["emoji"]) for i in data["items"]] == [
        ("Käse", "🧀"), ("Käse", "🧀"), ("", None),
    ]
    r = await client.patch(f"/photos/{loose['photo']['id']}", json={"label": "x"}, headers=h(code))
    assert r.status_code == 404 and r.json()["detail"] == "photo not found"


async def test_forget_photo(client):
    code = await new_list(client)
    ctx = client.app.state.ctx
    used = (await upload(client, code, "Brot", persist=True))["created"][0]
    unused = (await upload(client, code, "Käse", persist=True))["created"][0]
    await client.delete(f"/items/{unused['id']}", headers=h(code))
    r = await client.delete(f"/photos/{used['photo']['id']}", headers=h(code))
    assert r.status_code == 200 and r.json()["ok"] is True
    r = await client.delete(f"/photos/{unused['photo']['id']}", headers=h(code))
    data = await get_list(client, code)
    assert r.json()["revision"] == data["revision"]
    assert data["photos"] == [] and [i["text"] for i in data["items"]] == ["Brot"]
    r = await client.delete(f"/photos/{used['photo']['id']}", headers=h(code))
    assert r.status_code == 404
    lid = await list_id_of(client, code)
    await cleanup.run_once(ctx.store, ctx.notifier, ctx.settings, int(time.time()) + 61 * 60)
    assert ctx.store.image_path(lid, used["photo"]["name"]).is_file()      # still on an item
    assert not ctx.store.image_path(lid, unused["photo"]["name"]).exists()


async def test_photo_endpoints_isolated(client):
    a, b = await new_list(client, "A"), await new_list(client, "B")
    item = (await upload(client, a, "Brot", persist=True))["created"][0]
    pid, name = item["photo"]["id"], item["photo"]["name"]
    assert (await get_list(client, b))["photos"] == []
    for method, path, kw in (
        ("PUT", f"/photos/{pid}/thumb", {"content": THUMB}),
        ("PATCH", f"/photos/{pid}", {"json": {"label": "x"}}),
        ("DELETE", f"/photos/{pid}", {}),
        ("POST", "/items", {"json": {"photo_id": pid}}),
        ("PATCH", f"/items/{item['id']}", {"json": {"persist": False}}),
        ("GET", f"/images/{name}", {"params": {"size": "thumb"}}),
    ):
        r = await client.request(method, path, headers=h(b), **kw)
        assert r.status_code == 404, (method, path)
    assert len((await get_list(client, a))["photos"]) == 1


async def test_photo_changes_wake_long_polls(client):
    code = await new_list(client)
    item = (await upload(client, code, "Brot", persist=True))["created"][0]
    pid = item["photo"]["id"]
    notifier = client.app.state.ctx.notifier
    for method, path, kw in (
        ("PUT", f"/photos/{pid}/thumb", {"content": THUMB}),
        ("PATCH", f"/photos/{pid}", {"json": {"label": "Käse"}}),
        ("DELETE", f"/photos/{pid}", {}),
    ):
        since = (await get_list(client, code))["revision"]
        poll = asyncio.create_task(client.get("/events", params={"since": since}, headers=h(code)))
        while not any(notifier.waiting(i) for i in range(1, 5)):
            await asyncio.sleep(0.01)
        assert (await client.request(method, path, headers=h(code), **kw)).status_code == 200
        r = await asyncio.wait_for(poll, 3)
        assert r.json() == {"revision": since + 1}


# --- long polling ---------------------------------------------------------


async def test_events_immediate_wake_and_timeout(make_settings):
    async with client_for(make_settings(long_poll_seconds=5)) as c:
        code = await new_list(c)
        await c.post("/items", json={"text": "Milch"}, headers=h(code))
        r = await c.get("/events", params={"since": 0}, headers=h(code))
        assert r.json() == {"revision": 1}

        started = time.monotonic()
        poll = asyncio.create_task(c.get("/events", params={"since": 1}, headers=h(code)))
        store_notifier = c.app.state.ctx.notifier
        while not any(store_notifier.waiting(i) for i in range(1, 5)):
            await asyncio.sleep(0.01)
        await c.post("/items", json={"text": "Brot"}, headers=h(code))
        r = await asyncio.wait_for(poll, 3)
        assert r.json() == {"revision": 2}
        assert time.monotonic() - started < 3

    async with client_for(make_settings(long_poll_seconds=0.2)) as c:
        code = await new_list(c)
        started = time.monotonic()
        r = await c.get("/events", params={"since": 0}, headers=h(code))
        assert r.json() == {"revision": 0}
        assert 0.15 < time.monotonic() - started < 2


async def test_events_404_when_list_removed_by_cleanup(make_settings):
    async with client_for(make_settings(long_poll_seconds=5)) as c:
        code = await new_list(c)
        ctx = c.app.state.ctx
        poll = asyncio.create_task(c.get("/events", params={"since": 0}, headers=h(code)))
        while not any(ctx.notifier.waiting(i) for i in range(1, 5)):
            await asyncio.sleep(0.01)
        # cleanup runs "later": the empty list is 31 days old by then
        assert await cleanup.run_once(ctx.store, ctx.notifier, ctx.settings,
                                      int(time.time()) + 31 * DAY) == 1
        r = await asyncio.wait_for(poll, 3)
        assert r.status_code == 404 and r.json() == {"detail": "list_not_found"}
        assert (await c.get("/list", headers=h(code))).status_code == 404


# --- rate limits ----------------------------------------------------------


async def test_rate_limit_create(make_settings):
    async with client_for(make_settings({"SHOPPINGLIST_RATE_CREATE_PER_HOUR": "2"})) as c:
        await new_list(c)
        await new_list(c)
        r = await c.post("/lists", json={"name": "x"})
        assert r.status_code == 429
        assert r.json() == {"detail": "rate_limited"}
        assert int(r.headers["retry-after"]) >= 1


async def test_rate_limit_create_per_day(make_settings):
    env = {"SHOPPINGLIST_RATE_CREATE_PER_HOUR": "0", "SHOPPINGLIST_RATE_CREATE_PER_DAY": "1"}
    async with client_for(make_settings(env)) as c:
        await new_list(c)
        assert (await c.post("/lists", json={"name": "x"})).status_code == 429


async def test_rate_limit_not_found_limits_only_misses(make_settings):
    async with client_for(make_settings({"SHOPPINGLIST_RATE_NOT_FOUND_PER_MINUTE": "2"})) as c:
        code = await new_list(c)
        for _ in range(2):
            assert (await c.get("/list", headers=h(codes.generate()))).status_code == 404
        r = await c.get("/list", headers=h(codes.generate()))
        assert r.status_code == 429 and "retry-after" in r.headers
        # only misses are limited: a valid code from the same IP (NAT, CGNAT)
        # keeps working and does not use up the bucket
        for _ in range(3):
            assert (await c.get("/list", headers=h(code))).status_code == 200
        assert (await c.get("/list")).status_code == 429


async def test_rate_limit_writes_and_photos(make_settings):
    env = {"SHOPPINGLIST_RATE_WRITES_PER_MINUTE": "3", "SHOPPINGLIST_RATE_PHOTOS_PER_HOUR": "1"}
    async with client_for(make_settings(env)) as c:
        a, b = await new_list(c), await new_list(c)
        assert (await c.post("/photos", content=JPEG, headers=h(a))).status_code == 200
        assert (await c.post("/photos", content=JPEG, headers=h(a))).status_code == 429
        assert (await c.patch("/list", json={"name": "y"}, headers=h(a))).status_code == 200
        assert (await c.post("/items", json={"text": "z"}, headers=h(a))).status_code == 429
        # reads are not limited, other lists have their own bucket
        assert (await c.get("/list", headers=h(a))).status_code == 200
        assert (await c.post("/items", json={"text": "z"}, headers=h(b))).status_code == 200


# --- landing page / app links ---------------------------------------------


async def test_landing_page(client, web_build):
    r = await client.get('/')
    assert r.status_code == 200
    assert 'id="app"' in r.text
    assert "connect-src 'self'" in r.headers['content-security-policy']
    assert r.headers['referrer-policy'] == 'no-referrer'


async def test_landing_escapes_api_url(make_settings, web_build):
    evil = 'https://x.example/"</script><img src=x onerror=alert(1)>'
    async with client_for(make_settings({"SHOPPINGLIST_API_URL": evil})) as c:
        html = (await c.get('/')).text
    assert '<img src=x' not in html


async def test_api_prefix(make_settings, web_build):
    async with client_for(make_settings({"SHOPPINGLIST_API_PREFIX": "api"})) as c:
        assert (await c.get("/api/healthz")).json() == {"ok": True}
        assert (await c.get("/healthz")).status_code == 404
        code = await new_list(c, prefix="/api")
        r = await c.post("/api/items", json={"text": "Milch"}, headers=h(code))
        assert len(r.json()["created"]) == 1
        assert len((await c.get("/api/list", headers=h(code))).json()["items"]) == 1
        assert (await c.get("/list", headers=h(code))).status_code == 404
        assert 'id="app"' in (await c.get("/api/")).text
        assert "api_url" in (await c.get("/api/info")).json()


async def test_invalid_json_body(client):
    r = await client.post("/lists", content=b"{", headers={"Content-Type": "application/json"})
    assert r.status_code == 422
    assert json.loads(r.text)["detail"]


@pytest.mark.parametrize("header,lang", [
    (None, "en"),
    ("", "en"),
    ("de", "de"),
    ("de-AT", "de"),
    ("fr, en;q=0.5, de;q=0.4", "en"),
    ("en;q=0.3, de-DE;q=0.8", "de"),
    ("de;q=0", "en"),               # q=0 = "not acceptable"
    ("de;q=0, en;q=0", "en"),
    ("DE;Q=0.0", "en"),
    ("de;q=bogus, en;q=0.1", "en"),
    ("*", "en"),
])
def test_pick_lang(header, lang):
    from app.landing import pick_lang

    assert pick_lang(header) == lang


async def test_thumbnail_for_orphaned_photo_is_refused(client):
    code = await new_list(client)
    item = (await upload(client, code, ""))["created"][0]
    await client.delete(f"/items/{item['id']}", headers=h(code))
    r = await client.put(f"/photos/{item['photo']['id']}/thumb", content=THUMB, headers=h(code))
    assert r.status_code == 404 and r.json()["detail"] == "photo not found"
    lid = await list_id_of(client, code)
    folder = client.app.state.ctx.store.image_path(lid, item["photo"]["name"]).parent
    assert [p.name for p in folder.iterdir()] == [item["photo"]["name"]]


async def test_thumbnail_move_failure_leaves_no_thumb(client, monkeypatch):
    from app import main

    code = await new_list(client)
    item = (await upload(client, code, ""))["created"][0]
    pid, name = item["photo"]["id"], item["photo"]["name"]

    def fail(*_args):
        raise OSError("disk full")

    monkeypatch.setattr(main.os, "replace", fail)
    with pytest.raises(OSError):
        await client.put(f"/photos/{pid}/thumb", content=THUMB, headers=h(code))
    monkeypatch.undo()
    assert (await get_list(client, code))["items"][0]["photo"]["thumb"] is False
    lid = await list_id_of(client, code)
    folder = client.app.state.ctx.store.image_path(lid, name).parent
    assert [p.name for p in folder.iterdir()] == [name]  # temp file removed
    # a retry works (no stale has_thumb -> no 409)
    r = await client.put(f"/photos/{pid}/thumb", content=THUMB, headers=h(code))
    assert r.status_code == 200
    r = await client.get(f"/images/{name}", params={"size": "thumb"}, headers=h(code))
    assert r.content == THUMB


async def test_typed_emoji_survives_reuse_and_rename(client):
    code = await new_list(client)
    item = (await upload(client, code, "🦄 Käse", persist=True))["created"][0]
    assert (item["text"], item["emoji"]) == ("Käse", "🦄")
    pid = item["photo"]["id"]
    assert (await get_list(client, code))["photos"][0]["label"] == "🦄 Käse"
    (again,) = (await client.post("/items", json={"photo_id": pid}, headers=h(code))).json()["created"]
    assert (again["text"], again["emoji"]) == ("Käse", "🦄")
    # auto emoji: same result as before (label "🍞 Brot" resolves to 🍞 + Brot)
    brot = (await upload(client, code, "Brot", persist=True))["created"][0]
    (reused,) = (await client.post("/items", json={"photo_id": brot["photo"]["id"]},
                                   headers=h(code))).json()["created"]
    assert (reused["text"], reused["emoji"]) == ("Brot", "🍞")
    # rename: typed emoji wins, else the automatic one; label = emoji + text
    r = await client.patch(f"/photos/{pid}", json={"label": "🦄 Gouda"}, headers=h(code))
    assert r.json()["photo"]["label"] == "🦄 Gouda"
    r = await client.patch(f"/photos/{pid}", json={"label": "Käse"}, headers=h(code))
    assert r.json()["photo"]["label"] == "🧀 Käse"
    items = [i for i in (await get_list(client, code))["items"] if i["photo"]["id"] == pid]
    assert {(i["text"], i["emoji"]) for i in items} == {("Käse", "🧀")}
    # 1-200 on the full label as sent
    r = await client.patch(f"/photos/{pid}", json={"label": "🦄 " + "x" * 198}, headers=h(code))
    assert r.status_code == 200  # 200 characters
    r = await client.patch(f"/photos/{pid}", json={"label": "🦄 " + "x" * 199}, headers=h(code))
    assert r.status_code == 400


async def test_move_items_shared_order(client):
    code = await new_list(client)

    async def texts():
        return [i["text"] for i in (await client.get("/list", headers=h(code))).json()["items"]]

    created = (await client.post("/items", json={"text": "A, B, C, D"}, headers=h(code))).json()["created"]
    a, b, c, d = (i["id"] for i in created)
    assert await texts() == ["A", "B", "C", "D"]

    before = (await client.get("/list", headers=h(code))).json()["revision"]
    r = await client.post(f"/items/{d}/move", json={"after": None}, headers=h(code))
    assert r.json() == {"ok": True, "revision": before + 1}
    assert await texts() == ["D", "A", "B", "C"]
    await client.post(f"/items/{d}/move", json={"after": b}, headers=h(code))
    assert await texts() == ["A", "B", "D", "C"]

    # New items go to the end; a checked-off item that is added again
    # keeps its place.
    await client.patch(f"/items/{a}", json={"done": True}, headers=h(code))
    await client.post("/items", json={"text": "E, a"}, headers=h(code))
    assert await texts() == ["A", "B", "D", "C", "E"]

    assert (await client.post(f"/items/{a}/move", json={"after": a}, headers=h(code))).status_code == 400
    assert (await client.post(f"/items/{a}/move", json={"after": 999999}, headers=h(code))).status_code == 404
    assert (await client.post(f"/items/999999/move", json={"after": None}, headers=h(code))).status_code == 404
    other = await new_list(client)
    assert (await client.post(f"/items/{a}/move", json={"after": None}, headers=h(other))).status_code == 404

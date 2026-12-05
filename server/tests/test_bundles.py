"""Share bundles: encrypted code lists behind a one-time token."""

import pytest

from app import bundles, codes
from app.store import DAY
from tests.test_api import client, client_for, new_list

pytestmark = pytest.mark.anyio

NOW = 1_800_000_000


def norm():
    return codes.normalize(codes.generate())


def test_token_is_normalized_crockford():
    token = bundles.generate()
    assert codes.normalize(token) == token


def test_seal_roundtrip_and_hides_codes():
    token, listcodes = bundles.generate(), [norm(), norm()]
    payload = bundles.seal(token, listcodes)
    assert bundles.unseal(token, payload) == listcodes
    for code in listcodes:
        assert code.encode() not in payload
    assert token.encode() not in payload
    assert bundles.token_hash(token) not in payload.hex()


def test_unseal_with_wrong_token_fails():
    payload = bundles.seal(bundles.generate(), [norm(), norm()])
    with pytest.raises(ValueError):
        bundles.unseal(bundles.generate(), payload)


def test_hash_and_key_are_separated():
    token = bundles.generate()
    assert bundles.token_hash(token) != bundles._key(token).hex()


async def test_store_bundle_roundtrip_and_expiry(store):
    await store.create_bundle("h1", b"payload", NOW, NOW + 7 * DAY)
    assert await store.find_bundle("h1", NOW) == b"payload"
    assert await store.find_bundle("h1", NOW + 7 * DAY) is None
    assert await store.find_bundle("other", NOW) is None


async def test_list_names_returns_only_existing(store):
    key = codes.hash_code(norm())
    await store.create_list(key, "Food", NOW)
    assert await store.list_names([key, "missing"]) == {key: "Food"}


async def test_delete_expired_removes_old_bundles(store):
    await store.create_bundle("old", b"x", NOW - 8 * DAY, NOW - DAY)
    await store.create_bundle("new", b"y", NOW, NOW + DAY)
    await store.delete_expired(NOW, 30, 90)
    assert await store.find_bundle("new", NOW) == b"y"
    assert await store.find_bundle("old", NOW - 2 * DAY) is None


BUNDLE = "X-ShoppingList-Bundle"


async def make_bundle(c, *names):
    listcodes = [await new_list(c, n) for n in names]
    r = await c.post("/bundles", json={"codes": listcodes})
    assert r.status_code == 201, r.text
    return listcodes, r.json()["token"]


async def test_create_and_get_bundle(client):
    listcodes, token = await make_bundle(client, "Food", "Clothes")
    assert len(token) == 26 and codes.normalize(token) == token
    r = await client.get("/bundle", headers={BUNDLE: token.upper()})
    assert r.status_code == 200
    assert r.json() == {"lists": [
        {"code": listcodes[0], "name": "Food"},
        {"code": listcodes[1], "name": "Clothes"},
    ]}


async def test_bundle_codes_are_normalized_and_deduplicated(client):
    a, b = await new_list(client, "A"), await new_list(client, "B")
    r = await client.post("/bundles", json={"codes": [a.upper(), a.replace("-", ""), b]})
    token = r.json()["token"]
    lists = (await client.get("/bundle", headers={BUNDLE: token})).json()["lists"]
    assert [x["name"] for x in lists] == ["A", "B"]


@pytest.mark.parametrize("count", [1, 21])
async def test_bundle_size_limits(client, count):
    listcodes = [codes.generate() for _ in range(count)]
    r = await client.post("/bundles", json={"codes": listcodes})
    assert r.status_code == 422
    assert r.json() == {"detail": "bundle_size"}


async def test_bundle_with_unknown_code_is_refused(client):
    a = await new_list(client, "A")
    r = await client.post("/bundles", json={"codes": [a, codes.generate()]})
    assert r.status_code == 404
    assert r.json() == {"detail": "list_not_found"}


async def test_deleted_list_is_left_out_and_empty_bundle_is_gone(client):
    listcodes, token = await make_bundle(client, "Food", "Clothes")
    store = client.app.state.ctx.store
    async with store.write() as conn:
        await conn.execute("DELETE FROM lists WHERE name='Food'")
    lists = (await client.get("/bundle", headers={BUNDLE: token})).json()["lists"]
    assert [x["name"] for x in lists] == ["Clothes"]
    async with store.write() as conn:
        await conn.execute("DELETE FROM lists")
    r = await client.get("/bundle", headers={BUNDLE: token})
    assert r.status_code == 404 and r.json() == {"detail": "bundle_not_found"}


@pytest.mark.parametrize("headers", [{}, {BUNDLE: "nope"}, {BUNDLE: codes.generate()}])
async def test_unknown_bundle(client, headers):
    r = await client.get("/bundle", headers=headers)
    assert r.status_code == 404 and r.json() == {"detail": "bundle_not_found"}


async def test_expired_bundle(client, monkeypatch):
    import types

    import app.api.bundles as bundles_api

    _, token = await make_bundle(client, "A", "B")
    later = bundles_api.time.time() + 7 * DAY + 1
    monkeypatch.setattr(bundles_api, "time", types.SimpleNamespace(time=lambda: later))
    assert (await client.get("/bundle", headers={BUNDLE: token})).status_code == 404


async def test_database_holds_neither_codes_nor_token(client):
    listcodes, token = await make_bundle(client, "A", "B")
    store = client.app.state.ctx.store
    async with store._read() as conn:
        cur = await conn.execute("SELECT token_hash, payload FROM bundles")
        token_hash, payload = await cur.fetchone()
    blob = token_hash.encode() + bytes(payload)
    assert token.encode() not in blob
    for code in listcodes:
        assert codes.normalize(code).encode() not in blob


async def test_bundle_does_not_touch_last_access(client):
    _, token = await make_bundle(client, "A", "B")
    store = client.app.state.ctx.store
    async with store.write() as conn:
        await conn.execute("UPDATE lists SET last_access_at=1")
    await client.get("/bundle", headers={BUNDLE: token})
    async with store._read() as conn:
        cur = await conn.execute("SELECT DISTINCT last_access_at FROM lists")
        assert [r[0] for r in await cur.fetchall()] == [1]


async def test_rate_limit_bundles(make_settings):
    async with client_for(make_settings({"SHOPPINGLIST_RATE_BUNDLES_PER_HOUR": "1"})) as c:
        listcodes = [await new_list(c, "A"), await new_list(c, "B")]
        assert (await c.post("/bundles", json={"codes": listcodes})).status_code == 201
        r = await c.post("/bundles", json={"codes": listcodes})
        assert r.status_code == 429 and "Retry-After" in r.headers


async def test_not_found_limit_covers_bundle_misses(make_settings):
    async with client_for(make_settings({"SHOPPINGLIST_RATE_NOT_FOUND_PER_MINUTE": "1"})) as c:
        assert (await c.get("/bundle", headers={BUNDLE: codes.generate()})).status_code == 404
        assert (await c.get("/bundle", headers={BUNDLE: codes.generate()})).status_code == 429

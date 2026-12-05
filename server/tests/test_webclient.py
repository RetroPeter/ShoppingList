from pathlib import Path
import pytest
from tests.test_api import client_for

pytestmark = pytest.mark.anyio


async def test_web_shell_and_api(make_settings, web_build):
    async with client_for(make_settings()) as c:
        root = await c.get("/")
        assert root.status_code == 200
        assert 'id="app"' in root.text
        assert "connect-src 'self'" in root.headers["content-security-policy"]
        assert root.headers["cache-control"] == "no-cache"
        assert "api_url" in (await c.get("/info")).json()
        assert (await c.get("/list")).status_code == 404
        assert (await c.get("/missing")).status_code == 404
        assert (await c.get("/assets/missing.js")).status_code == 404
        assert (await c.get("/assets/main-12345678.js")).status_code == 200


async def test_prefix_and_missing_build(make_settings, web_build):
    async with client_for(make_settings({"SHOPPINGLIST_API_PREFIX": "einkauf"})) as c:
        assert (await c.get("/einkauf")).status_code in (307, 308)
        assert (await c.get("/einkauf/")).status_code == 200
        assert (await c.get("/einkauf/assets/main-12345678.js")).status_code == 200
        assert (await c.get("/info")).status_code == 404
        (web_build / "index.html").unlink()
        assert (await c.get("/einkauf/")).status_code == 503
        assert (await c.get("/einkauf/healthz")).json() == {"ok": True}


async def test_private_responses_are_not_cached(make_settings, web_build):
    async with client_for(make_settings()) as c:
        for path in ["/list", "/events", "/images/missing.jpg", "/bundle"]:
            assert (await c.get(path)).headers["cache-control"] == "no-store"
        created = await c.post("/lists", json={"name": "Test"})
        assert created.headers["cache-control"] == "no-store"
        # Answers that carry list codes: never stored by browsers or proxies.
        bundle = await c.post("/bundles", json={"codes": []})
        assert bundle.headers["cache-control"] == "no-store"


async def test_shell_supplies_actual_poll_interval(make_settings, web_build):
    (web_build / "index.html").write_text(
        '<meta name="shoppinglist-poll-seconds" content="__SHOPPINGLIST_POLL_SECONDS__">'
    )
    async with client_for(make_settings(long_poll_seconds=123)) as client:
        html = (await client.get("/")).text
        assert 'content="123"' in html

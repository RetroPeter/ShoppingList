import pytest


@pytest.fixture
def anyio_backend():
    # asyncio only: the server runs on asyncio (uvicorn), trio is not a dep.
    return "asyncio"


@pytest.fixture
async def store(tmp_path):
    from app.store import Store

    s = Store(tmp_path / "test.db", tmp_path / "images")
    await s.init()
    return s


BASE_ENV = {
    "SHOPPINGLIST_OPERATOR": "Jane Doe",
    "SHOPPINGLIST_CONTACT": "jane@example.org",
}


@pytest.fixture
def make_settings(tmp_path):
    """Settings on a tmp dir; keyword overrides replace fields after load
    (e.g. long_poll_seconds=0.3 for fast long-poll tests)."""
    import dataclasses

    from app import config

    def make(env: dict | None = None, **overrides):
        full = {"SHOPPINGLIST_DB": str(tmp_path / "data" / "test.db"), **BASE_ENV, **(env or {})}
        return dataclasses.replace(config.load(full), **overrides)

    return make


@pytest.fixture
def web_build(tmp_path, monkeypatch):
    from app import webclient
    directory = tmp_path / 'web'
    (directory / 'assets').mkdir(parents=True)
    (directory / 'index.html').write_text('<!doctype html><html><body>ShoppingList<div id="app"></div><script src="./assets/main-12345678.js"></script></body></html>')
    (directory / 'assets' / 'main-12345678.js').write_text('console.log("shell")')
    monkeypatch.setattr(webclient, 'WEB_DIR', directory)
    return directory

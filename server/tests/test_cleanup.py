import asyncio

import pytest

from app import cleanup, codes
from app.notifier import Notifier
from app.store import DAY

pytestmark = pytest.mark.anyio

NOW = 1_800_000_000
IMG = "c" * 32 + ".jpg"


async def new_list(store, now):
    key = codes.hash_code(codes.normalize(codes.generate()))
    return await store.create_list(key, "L", now)


async def test_run_once_deletes_rows_dirs_and_wakes_waiters(store, make_settings):
    settings = make_settings()
    notifier = Notifier()
    old = await new_list(store, NOW - 31 * DAY)
    kept = await new_list(store, NOW - 29 * DAY)
    idle = await new_list(store, NOW - 91 * DAY)
    await store.add_items(idle, [("Milch", None)], None, NOW - 91 * DAY)
    path = store.image_path(idle, IMG)
    path.parent.mkdir(parents=True)
    path.write_bytes(b"\xff\xd8\xff")
    await store.add_photo(idle, "Brot", None, None, IMG, NOW - 91 * DAY, persist=True)

    waiter = asyncio.create_task(
        notifier.wait(old, 0, lambda: store.revision(old), timeout=5)
    )
    while not notifier.waiting(old):
        await asyncio.sleep(0.01)

    assert await cleanup.run_once(store, notifier, settings, NOW) == 2
    assert await asyncio.wait_for(waiter, 1) is None  # woken, list gone
    assert await store.revision(old) is None
    assert await store.revision(idle) is None
    assert await store.revision(kept) == 0
    assert not path.parent.exists()
    assert await cleanup.run_once(store, notifier, settings, NOW) == 0


async def test_rules_follow_settings(store, make_settings):
    notifier = Notifier()
    old = await new_list(store, NOW - 31 * DAY)
    off = make_settings({"SHOPPINGLIST_CLEANUP_EMPTY_DAYS": "0"})
    assert await cleanup.run_once(store, notifier, off, NOW) == 0
    assert await store.revision(old) == 0
    short = make_settings({"SHOPPINGLIST_CLEANUP_EMPTY_DAYS": "40"})
    assert await cleanup.run_once(store, notifier, short, NOW) == 0
    assert await cleanup.run_once(store, notifier, make_settings(), NOW) == 1


async def test_loop_runs_at_start_repeats_and_survives_errors(store, make_settings, caplog):
    settings = make_settings(cleanup_interval_minutes=0.05 / 60)  # every 50 ms
    calls = []

    class FlakyStore:
        async def delete_expired(self, now, empty_days, idle_days):
            calls.append(now)
            if len(calls) == 1:
                raise RuntimeError("disk on fire")
            return []

        async def delete_orphaned_photos(self, before):
            return []

    task = asyncio.create_task(
        cleanup.loop(FlakyStore(), Notifier(), settings, clock=lambda: NOW)
    )
    try:
        while len(calls) < 3:
            await asyncio.sleep(0.01)
    finally:
        task.cancel()
        with pytest.raises(asyncio.CancelledError):
            await task
    assert calls[:3] == [NOW, NOW, NOW]
    assert "cleanup failed" in caplog.text


async def test_run_once_deletes_orphaned_photos_after_the_grace_time(store, make_settings):
    settings = make_settings({"SHOPPINGLIST_PHOTO_GRACE_MINUTES": "10"})
    lid = await new_list(store, NOW)
    names = ["d" * 32 + ".jpg", "e" * 32 + ".jpg", "f" * 32 + ".jpg"]
    for name in names:
        path = store.image_path(lid, name)
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_bytes(b"\xff\xd8\xff")
        store.thumb_path(lid, name).write_bytes(b"\xff\xd8\xff")
    old, _, _ = await store.add_photo(lid, "", None, None, names[0], NOW)
    fresh, _, _ = await store.add_photo(lid, "", None, None, names[1], NOW)
    await store.add_photo(lid, "Brot", None, None, names[2], NOW, persist=True)
    await store.delete_item(lid, old["id"], NOW - 601)
    await store.delete_item(lid, fresh["id"], NOW - 599)
    rev = await store.revision(lid)

    assert await cleanup.run_once(store, Notifier(), settings, NOW) == 0  # no list deleted
    assert not store.image_path(lid, names[0]).exists()
    assert not store.thumb_path(lid, names[0]).exists()
    for name in names[1:]:
        assert store.image_path(lid, name).exists()
    assert await store.photo_file(lid, names[0]) is None
    assert await store.photo_file(lid, names[1]) is False
    assert await store.revision(lid) == rev
    # grace 0: everything orphaned before now goes
    zero = make_settings({"SHOPPINGLIST_PHOTO_GRACE_MINUTES": "0"})
    await cleanup.run_once(store, Notifier(), zero, NOW)
    assert not store.image_path(lid, names[1]).exists()
    assert store.image_path(lid, names[2]).exists()  # remembered

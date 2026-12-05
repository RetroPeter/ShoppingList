"""Background task: delete inactive lists together with their photos, and
orphaned photos after SHOPPINGLIST_PHOTO_GRACE_MINUTES.

Runs inside the server process (once at start, then every
SHOPPINGLIST_CLEANUP_INTERVAL_MINUTES) because only this process can wake
the long-polling clients of a deleted list. Logs a count only - never
names, codes or contents.
"""

import asyncio
import logging
import time
from collections.abc import Callable

from .config import Settings
from .notifier import Notifier
from .store import Store

log = logging.getLogger("shoppinglist")


async def run_once(store: Store, notifier: Notifier, settings: Settings, now: int) -> int:
    """One cleanup pass; returns the number of deleted lists."""
    ids = await store.delete_expired(
        now, settings.cleanup_empty_days, settings.cleanup_idle_days
    )
    if ids:
        # Rows are committed away first: a crash before this line leaves
        # orphaned files, never rows pointing at missing ones.
        await asyncio.to_thread(store.remove_list_dirs, ids)
        # Waiting /events requests re-read the revision, get None and answer
        # 404 list_not_found.
        for list_id in ids:
            notifier.notify(list_id)
        log.info("cleanup: deleted %d inactive list(s)", len(ids))
    # Orphaned photos are invisible to clients: no notify needed.
    photos = await store.delete_orphaned_photos(now - settings.photo_grace_minutes * 60)
    if photos:
        await asyncio.to_thread(store.remove_photo_files, photos)
        log.info("cleanup: deleted %d orphaned photo(s)", len(photos))
    return len(ids)


async def loop(
    store: Store,
    notifier: Notifier,
    settings: Settings,
    clock: Callable[[], float] = time.time,
) -> None:
    """Run forever (until cancelled); a failed pass is logged and retried
    at the next interval."""
    while True:
        try:
            await run_once(store, notifier, settings, int(clock()))
        except Exception:
            log.exception("cleanup failed")
        await asyncio.sleep(settings.cleanup_interval_minutes * 60)

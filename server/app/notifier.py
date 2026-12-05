"""Per-list wait/wake for long polling (/events).

In-process only: works because the server runs as exactly one process.
Writes from outside the process (manual sqlite3) show after the next
timeout. PostgreSQL later: replace with LISTEN/NOTIFY.
"""

import asyncio
from collections.abc import Awaitable, Callable


class Notifier:
    def __init__(self) -> None:
        self._waiters: dict[int, set[asyncio.Event]] = {}

    def waiting(self, list_id: int) -> int:
        """Number of waiters on a list (for tests and diagnostics)."""
        return len(self._waiters.get(list_id, ()))

    async def wait(
        self,
        list_id: int,
        since: int,
        read_revision: Callable[[], Awaitable[int | None]],
        timeout: float,
    ) -> int | None:
        """Return once the list's revision is > since, or after timeout.

        Returns the current revision, or None if the list no longer exists.
        The waiter is registered BEFORE the revision is read: a write that
        commits after the read calls notify() and sets our event, so its
        wake-up cannot be lost between read and wait.
        """
        loop = asyncio.get_running_loop()
        deadline = loop.time() + timeout
        event = asyncio.Event()
        waiters = self._waiters.setdefault(list_id, set())
        waiters.add(event)
        try:
            while True:
                # Clear before reading: a notify after this point wakes us.
                event.clear()
                revision = await read_revision()
                remaining = deadline - loop.time()
                if revision is None or revision > since or remaining <= 0:
                    return revision
                try:
                    await asyncio.wait_for(event.wait(), remaining)
                except asyncio.TimeoutError:
                    pass
        finally:
            waiters.discard(event)
            # Drop the entry with its last waiter; compare identity in case
            # the entry was already replaced by a newer set.
            if not waiters and self._waiters.get(list_id) is waiters:
                del self._waiters[list_id]

    def notify(self, list_id: int) -> None:
        """Wake every waiter of a list. Call after the write committed."""
        for event in self._waiters.get(list_id, ()):
            event.set()

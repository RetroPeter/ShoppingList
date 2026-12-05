import asyncio

import pytest

from app.notifier import Notifier

pytestmark = pytest.mark.anyio


class Rev:
    def __init__(self, value=0):
        self.value = value
        self.reads = 0

    async def __call__(self):
        self.reads += 1
        return self.value


async def test_returns_immediately_when_newer():
    n = Notifier()
    rev = Rev(5)
    assert await asyncio.wait_for(n.wait(1, 4, rev, 10), 1) == 5
    assert n.waiting(1) == 0


async def test_returns_none_when_list_vanished():
    n = Notifier()
    assert await asyncio.wait_for(n.wait(1, 0, Rev(None), 10), 1) is None


async def test_wakes_on_notify():
    n = Notifier()
    rev = Rev(3)
    task = asyncio.create_task(n.wait(1, 3, rev, 10))
    await asyncio.sleep(0.05)
    assert not task.done()
    assert n.waiting(1) == 1
    rev.value = 4
    n.notify(1)
    assert await asyncio.wait_for(task, 1) == 4
    assert n.waiting(1) == 0


async def test_notify_other_list_does_not_wake():
    n = Notifier()
    rev = Rev(3)
    task = asyncio.create_task(n.wait(1, 3, rev, 0.3))
    await asyncio.sleep(0.05)
    n.notify(2)
    await asyncio.sleep(0.05)
    assert not task.done()
    assert await task == 3


async def test_timeout_returns_current_revision():
    n = Notifier()
    rev = Rev(7)
    loop = asyncio.get_running_loop()
    started = loop.time()
    assert await n.wait(1, 7, rev, 0.2) == 7
    assert loop.time() - started >= 0.19
    assert n.waiting(1) == 0


async def test_notify_between_register_and_read_not_lost():
    """A write that commits after the waiter registered but whose notify()
    fires before the waiter starts waiting must still wake it."""
    n = Notifier()
    state = {"value": 1}

    async def read():
        value = state["value"]
        # the write lands and notifies right after our (stale) read
        state["value"] = 2
        n.notify(1)
        return value

    result = await asyncio.wait_for(n.wait(1, 1, read, 10), 1)
    assert result == 2


async def test_spurious_notify_keeps_waiting():
    n = Notifier()
    rev = Rev(3)
    task = asyncio.create_task(n.wait(1, 3, rev, 10))
    await asyncio.sleep(0.05)
    n.notify(1)  # nothing changed
    await asyncio.sleep(0.05)
    assert not task.done()
    rev.value = 4
    n.notify(1)
    assert await asyncio.wait_for(task, 1) == 4


async def test_many_waiters_and_cleanup():
    n = Notifier()
    rev = Rev(0)
    tasks = [asyncio.create_task(n.wait(1, 0, rev, 10)) for _ in range(5)]
    await asyncio.sleep(0.05)
    assert n.waiting(1) == 5
    rev.value = 1
    n.notify(1)
    assert await asyncio.wait_for(asyncio.gather(*tasks), 1) == [1] * 5
    assert n.waiting(1) == 0
    assert not n._waiters


async def test_cancelled_waiter_is_removed():
    n = Notifier()
    task = asyncio.create_task(n.wait(1, 0, Rev(0), 10))
    await asyncio.sleep(0.05)
    task.cancel()
    with pytest.raises(asyncio.CancelledError):
        await task
    assert not n._waiters


async def test_list_deleted_while_waiting():
    n = Notifier()
    rev = Rev(2)
    task = asyncio.create_task(n.wait(1, 2, rev, 10))
    await asyncio.sleep(0.05)
    rev.value = None
    n.notify(1)
    assert await asyncio.wait_for(task, 1) is None

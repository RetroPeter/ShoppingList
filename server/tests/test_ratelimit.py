import pytest

from app.ratelimit import RateLimiter, ip_key


class Clock:
    def __init__(self):
        self.now = 1000.0

    def __call__(self):
        return self.now


def test_allow_then_deny_with_retry_after():
    clock = Clock()
    rl = RateLimiter(clock=clock)
    for _ in range(3):
        assert rl.hit("create", "1.2.3.4", 3, 60) is None
    retry = rl.hit("create", "1.2.3.4", 3, 60)
    assert retry == pytest.approx(20.0)  # one token per 20 s
    clock.now += 10
    assert rl.hit("create", "1.2.3.4", 3, 60) == pytest.approx(10.0)
    clock.now += 10
    assert rl.hit("create", "1.2.3.4", 3, 60) is None
    assert rl.hit("create", "1.2.3.4", 3, 60) is not None


def test_denied_hit_does_not_consume():
    clock = Clock()
    rl = RateLimiter(clock=clock)
    assert rl.hit("b", "k", 1, 10) is None
    for _ in range(5):
        assert rl.hit("b", "k", 1, 10) == pytest.approx(10.0)
    clock.now += 10
    assert rl.hit("b", "k", 1, 10) is None


def test_refill_capped_at_limit():
    clock = Clock()
    rl = RateLimiter(clock=clock)
    assert rl.hit("b", "k", 2, 10) is None
    clock.now += 1000
    assert rl.hit("b", "k", 2, 10) is None
    assert rl.hit("b", "k", 2, 10) is None
    assert rl.hit("b", "k", 2, 10) is not None


def test_keys_and_buckets_are_independent():
    rl = RateLimiter(clock=Clock())
    assert rl.hit("create", "a", 1, 60) is None
    assert rl.hit("create", "a", 1, 60) is not None
    assert rl.hit("create", "b", 1, 60) is None
    assert rl.hit("notfound", "a", 1, 60) is None


def test_limit_zero_is_off():
    rl = RateLimiter(clock=Clock())
    for _ in range(1000):
        assert rl.hit("create", "a", 0, 60) is None


def test_prune_drops_full_buckets_only():
    clock = Clock()
    rl = RateLimiter(clock=clock)
    rl.hit("b", "old", 2, 10)
    clock.now += 3
    rl.hit("b", "new", 2, 10)
    clock.now += 3  # old: refilled after 5 s, new: not yet
    rl.prune(clock.now)
    assert len(rl) == 1
    # the surviving bucket still remembers its state
    rl.hit("b", "new", 2, 10)
    assert rl.hit("b", "new", 2, 10) is not None
    rl.prune()  # defaults to the clock
    clock.now += 100
    rl.prune()
    assert len(rl) == 0


def test_ip_key_v4_and_v6_prefix():
    assert ip_key("192.0.2.7") == "192.0.2.7"
    a = ip_key("2001:db8:1:2:aaaa::1")
    b = ip_key("2001:db8:1:2:ffff:ffff:ffff:ffff")
    c = ip_key("2001:db8:1:3::1")
    assert a == b == "2001:db8:1:2::/64"
    assert c != a
    # IPv4-mapped IPv6 counts as the IPv4 address
    assert ip_key("::ffff:192.0.2.7") == "192.0.2.7"


def test_ip_key_non_ip_passthrough():
    # e.g. the TestClient host or a unix socket peer
    assert ip_key("testclient") == "testclient"
    assert ip_key("") == ""


def test_peek_does_not_consume():
    clock = Clock()
    rl = RateLimiter(clock=clock)
    assert rl.peek("b", "k", 2, 10) is None  # unknown bucket = full
    assert len(rl) == 0
    assert rl.hit("b", "k", 2, 10) is None
    assert rl.peek("b", "k", 2, 10) is None
    assert rl.peek("b", "k", 2, 10) is None
    assert rl.hit("b", "k", 2, 10) is None
    assert rl.peek("b", "k", 2, 10) == pytest.approx(5.0)
    clock.now += 5
    assert rl.peek("b", "k", 2, 10) is None
    assert rl.peek("b", "k", 0, 10) is None  # 0 = no limit

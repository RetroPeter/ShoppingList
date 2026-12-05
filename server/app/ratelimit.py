"""In-memory token buckets for rate limiting.

Kept in RAM only (never written to disk or logs): the keys are client IPs
or list ids. Exactly one server process, so no shared state is needed.
"""

import ipaddress
import time
from collections.abc import Callable


class RateLimiter:
    def __init__(self, clock: Callable[[], float] = time.monotonic) -> None:
        self._clock = clock
        # (bucket, key) -> [tokens, last update, refill rate per second, capacity]
        self._buckets: dict[tuple[str, str], list[float]] = {}

    def __len__(self) -> int:
        return len(self._buckets)

    def hit(self, bucket: str, key: str, limit: int, per_seconds: float) -> float | None:
        """Take one token: None = allowed, else seconds until the next token.

        ``limit`` tokens per ``per_seconds``, refilled continuously; a burst
        of up to ``limit`` is allowed. ``limit`` 0 = no limit. A denied hit
        takes nothing, so retrying clients are not locked out for longer.
        """
        if limit <= 0:
            return None
        now = self._clock()
        rate = limit / per_seconds
        state = self._buckets.get((bucket, key))
        if state is None:
            state = self._buckets[(bucket, key)] = [float(limit), now, rate, float(limit)]
        else:
            state[0] = min(float(limit), state[0] + (now - state[1]) * rate)
            state[1], state[2], state[3] = now, rate, float(limit)
        if state[0] >= 1:
            state[0] -= 1
            return None
        return (1 - state[0]) / rate

    def peek(self, bucket: str, key: str, limit: int, per_seconds: float) -> float | None:
        """Like hit() but takes nothing: None = a hit would be allowed."""
        if limit <= 0:
            return None
        state = self._buckets.get((bucket, key))
        if state is None:
            return None
        rate = limit / per_seconds
        tokens = min(float(limit), state[0] + (self._clock() - state[1]) * rate)
        return None if tokens >= 1 else (1 - tokens) / rate

    def prune(self, now: float | None = None) -> None:
        """Forget buckets that have refilled completely (same as unused)."""
        if now is None:
            now = self._clock()
        self._buckets = {
            k: s for k, s in self._buckets.items()
            if s[0] + (now - s[1]) * s[2] < s[3]
        }


def ip_key(host: str) -> str:
    """Rate-limit key for a client address: IPv4 as is, IPv6 per /64.

    One IPv6 host usually owns a whole /64, so limiting single addresses
    would be trivial to bypass. Non-IP hosts (test client, unix socket) are
    used unchanged.
    """
    try:
        addr = ipaddress.ip_address(host)
    except ValueError:
        return host
    if isinstance(addr, ipaddress.IPv6Address):
        if addr.ipv4_mapped is not None:
            return str(addr.ipv4_mapped)
        return str(ipaddress.IPv6Network((addr, 64), strict=False))
    return str(addr)

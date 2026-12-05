"""List codes: the secret that grants access to one list.

128 random bits as Crockford Base32 (lowercase, 26 symbols = 130 bits, the
last 2 bits zero), shown in groups of 4: ``7kq2-m9xd-...-xx``. Only the
sha256 of the normalized form is stored - 128 bits of randomness need no
salt or KDF, and a DB leak does not expose any list.

The app and the CLI implement the same normalization; keep them in sync.
"""

import hashlib
import secrets

ALPHABET = "0123456789abcdefghjkmnpqrstvwxyz"
LENGTH = 26
GROUP = 4
_VALID = frozenset(ALPHABET)
# Characters people confuse with digits when typing a code off a screen.
_CONFUSABLES = str.maketrans({"o": "0", "i": "1", "l": "1"})


def generate_normalized() -> str:
    """A new random code in normalized form."""
    value = int.from_bytes(secrets.token_bytes(16), "big") << 2
    return "".join(
        ALPHABET[(value >> (5 * i)) & 31] for i in range(LENGTH - 1, -1, -1)
    )


def generate() -> str:
    """A new random code in grouped form."""
    return format(generate_normalized())


def normalize(raw: str) -> str | None:
    """Canonical form of a code in any spelling, or None if it is invalid."""
    norm = "".join(raw.lower().split()).replace("-", "").translate(_CONFUSABLES)
    if len(norm) != LENGTH or not _VALID.issuperset(norm):
        return None
    return norm


def format(norm: str) -> str:  # noqa: A001 - mirrors the spec's name
    """Grouped display form of a normalized code."""
    return "-".join(norm[i:i + GROUP] for i in range(0, len(norm), GROUP))


def hash_code(norm: str) -> str:
    """What the database stores for a normalized code."""
    return hashlib.sha256(norm.encode("ascii")).hexdigest()

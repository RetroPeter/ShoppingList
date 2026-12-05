"""Share bundles: several list codes behind one link.

The link carries ``#b<token>`` (128 random bits, Crockford Base32 like a
list code, ungrouped). The server stores only a lookup hash of the token
and the codes encrypted with a key derived from it: the database alone
reveals neither the token nor any list. Codes exist in clear only while a
request runs - as with every list access.

Encryption: keystream = SHAKE-256 of the key, XORed with the JSON of the
codes. Every token is drawn once, so a keystream is never reused.
"""

import hashlib
import json

from . import codes

_ID = b"shoppinglist-bundle-id:"
_KEY = b"shoppinglist-bundle-key:"


def generate() -> str:
    """A new random token in normalized form."""
    return codes.generate_normalized()


def token_hash(token: str) -> str:
    """Lookup key the database stores for a normalized token."""
    return hashlib.sha256(_ID + token.encode("ascii")).hexdigest()


def _key(token: str) -> bytes:
    return hashlib.sha256(_KEY + token.encode("ascii")).digest()


def _xor(token: str, data: bytes) -> bytes:
    stream = hashlib.shake_256(_key(token)).digest(len(data))
    return bytes(a ^ b for a, b in zip(data, stream))


def seal(token: str, listcodes: list[str]) -> bytes:
    return _xor(token, json.dumps(listcodes, separators=(",", ":")).encode("ascii"))


def unseal(token: str, payload: bytes) -> list[str]:
    """The normalized codes; ValueError when the payload does not decode."""
    try:
        value = json.loads(_xor(token, payload).decode("ascii"))
    except (UnicodeDecodeError, json.JSONDecodeError):
        raise ValueError("bundle payload") from None
    if not isinstance(value, list) or not all(isinstance(c, str) and codes.normalize(c) == c for c in value):
        raise ValueError("bundle payload")
    return value

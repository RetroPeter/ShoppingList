"""Repository layer: ALL SQL, transactions and schema migrations.

SQLite (WAL, aiosqlite) today; the SQL stays within a portable subset so a
PostgreSQL backend can replace this package later without touching callers:
``INSERT ... ON CONFLICT DO NOTHING`` (no ``INSERT OR IGNORE``),
``UPDATE/DELETE ... RETURNING``, no ``rowid`` / ``sqlite_master`` / custom
functions, timestamps as BIGINT unix seconds, booleans as 0/1 integers.

Sync contract: every write runs in one transaction together with the bump
of its list's revision (single ``UPDATE ... RETURNING``, no
read-compute-write), and reads return items and revision from one
snapshot. Otherwise a client could store a revision that is newer than its
items and never see the change it missed.

Photos: one ``photos`` row per uploaded image, items point at it via
``items.photo_id`` (several items may share one photo). A photo is
*remembered* (``persistent``, with a ``label`` = emoji + text, see
``display_label``) or used by items; when neither holds any more it is
marked orphaned (``orphaned_at``) and the cleanup task deletes it after a
grace time, so an undo can still re-add it. Nothing but that cleanup
deletes photo rows (and cascades from a deleted list). The files live on
the filesystem (``<images>/<list_id>/<name>``, thumbnail ``<stem>.thumb.jpg``),
not in the DB, so switching databases means copying the tables 1:1. The
store only touches files when asked: the caller removes what a delete
returned (``remove_photo_files``, ``remove_list_dirs``) after the commit.

Case-insensitive uniqueness uses ``items.text_key`` = ``text.casefold()``,
computed in Python: SQL ``lower()`` only folds ASCII in SQLite ("Käse" and
"KÄSE" would both be allowed) and behaves differently on PostgreSQL.

Before pending migrations run on an existing database, ``init`` writes a
copy next to it (``<stem>.schema<old>-<UTC stamp>.db``); a failed copy
stops the start. Copies are never deleted by the server.

Layout: ``base`` (connections, shared SQL), ``schema`` (migrations),
``lists``, ``bundles``, ``items``, ``photos``, ``transfers``; ``Store``
combines them. ``rows`` holds shapes and constants, ``errors`` the
exceptions, ``files`` the photo file paths.
"""

from .bundles import BundlesMixin
from .errors import (
    BundleExists,
    Conflict,
    EmptyText,
    LabelRequired,
    ListExists,
    ListNotFound,
    NotAPhoto,
    NotFound,
    PhotoLimit,
    PhotoNotFound,
    StoreError,
    ThumbExists,
    TransferError,
)
from .items import ItemsMixin
from .lists import ListsMixin
from .photos import PhotosMixin
from .rows import DAY, TOUCH_INTERVAL, TRANSFER_TTL, ListRow, display_label, text_key
from .schema import MIGRATIONS, SchemaMixin
from .transfers import TransfersMixin


class Store(SchemaMixin, ListsMixin, BundlesMixin, ItemsMixin, PhotosMixin, TransfersMixin):
    """The one object callers use; each mixin owns one area of the schema."""


__all__ = [
    "DAY", "MIGRATIONS", "TOUCH_INTERVAL", "TRANSFER_TTL",
    "BundleExists", "Conflict", "EmptyText", "LabelRequired", "ListExists", "ListNotFound",
    "NotAPhoto", "NotFound", "PhotoLimit", "PhotoNotFound", "ThumbExists",
    "ListRow", "Store", "StoreError", "TransferError",
    "display_label", "text_key",
]

"""All environment variables, parsed and validated once at startup."""

from collections.abc import Mapping
from dataclasses import dataclass
from pathlib import Path

ENV_PREFIX = "SHOPPINGLIST_"
# Fixed limits (not configurable). The app scales photos to max. 1600 px
# JPEG (~0.3 MB); the cap only guards the disk against broken or hostile
# clients. Also shown in the privacy text ({{MAX_PHOTO_MB}}).
MAX_IMAGE_BYTES = 10 * 1024 * 1024
# Thumbnails: the app sends 256 px JPEG 75 (~20 KB).
MAX_THUMB_BYTES = 200 * 1024


class ConfigError(Exception):
    """Invalid configuration: the server must not start."""


@dataclass(frozen=True)
class Settings:
    db_path: Path
    images_dir: Path
    # "" for the root, else "/segment[/...]" without a trailing slash -
    # ready for APIRouter(prefix=...).
    api_prefix: str
    # Public URLs without a trailing slash; None when unset.
    api_url: str | None
    share_url: str | None
    long_poll_seconds: int
    cleanup_interval_minutes: int
    # 0 disables the rule.
    cleanup_empty_days: int
    cleanup_idle_days: int
    # 0 = no limit.
    rate_create_per_hour: int
    rate_create_per_day: int
    rate_writes_per_minute: int
    rate_photos_per_hour: int
    rate_not_found_per_minute: int
    rate_bundles_per_hour: int
    # Remembered photos per list; 0 = no limit.
    max_persistent_photos: int
    # Orphaned photos (no item, not remembered) stay this long for undo.
    photo_grace_minutes: int
    # Share bundles expire this many days after creation.
    bundle_days: int
    privacy: bool
    operator: str | None
    contact: str | None
    privacy_file: Path | None


def _str(env: Mapping[str, str], name: str) -> str | None:
    value = env.get(ENV_PREFIX + name, "").strip()
    return value or None


def _url(env: Mapping[str, str], name: str) -> str | None:
    value = _str(env, name)
    return value.rstrip("/") if value else None


def _int(env: Mapping[str, str], name: str, default: int, minimum: int = 0) -> int:
    key = ENV_PREFIX + name
    raw = env.get(key, "").strip()
    # Empty = unset: the compose files pass every variable as ${VAR:-}.
    if not raw:
        return default
    if not raw.isascii() or not raw.isdigit() or int(raw) < minimum:
        raise ConfigError(f"{key} must be an integer >= {minimum}, got {raw!r}")
    return int(raw)


def _prefix(raw: str) -> str:
    parts = [p for p in raw.split("/") if p]
    return "/" + "/".join(parts) if parts else ""


def load(env: Mapping[str, str]) -> Settings:
    """Build the settings from an environment mapping (usually os.environ)."""
    db_path = Path(_str(env, "DB") or "/data/shoppinglist.db")
    images = _str(env, "IMAGES")
    privacy_raw = (_str(env, "PRIVACY") or "on").lower()
    if privacy_raw not in ("on", "off"):
        raise ConfigError(f"{ENV_PREFIX}PRIVACY must be 'on' or 'off', got {privacy_raw!r}")
    privacy = privacy_raw == "on"
    operator = _str(env, "OPERATOR")
    contact = _str(env, "CONTACT")
    if privacy and not (operator and contact):
        raise ConfigError(
            f"privacy notice is on: set {ENV_PREFIX}OPERATOR and {ENV_PREFIX}CONTACT "
            f"(name and contact of whoever runs this server), or disable the "
            f"notice with {ENV_PREFIX}PRIVACY=off"
        )
    privacy_file = _str(env, "PRIVACY_FILE")
    return Settings(
        db_path=db_path,
        images_dir=Path(images) if images else db_path.parent / "images",
        api_prefix=_prefix(env.get(ENV_PREFIX + "API_PREFIX", "/")),
        api_url=_url(env, "API_URL"),
        share_url=_url(env, "SHARE_URL"),
        long_poll_seconds=_int(env, "LONG_POLL_SECONDS", 25, minimum=1),
        cleanup_interval_minutes=_int(env, "CLEANUP_INTERVAL_MINUTES", 60, minimum=1),
        cleanup_empty_days=_int(env, "CLEANUP_EMPTY_DAYS", 30),
        cleanup_idle_days=_int(env, "CLEANUP_IDLE_DAYS", 90),
        rate_create_per_hour=_int(env, "RATE_CREATE_PER_HOUR", 10),
        rate_create_per_day=_int(env, "RATE_CREATE_PER_DAY", 30),
        rate_writes_per_minute=_int(env, "RATE_WRITES_PER_MINUTE", 120),
        rate_photos_per_hour=_int(env, "RATE_PHOTOS_PER_HOUR", 30),
        rate_not_found_per_minute=_int(env, "RATE_NOT_FOUND_PER_MINUTE", 30),
        rate_bundles_per_hour=_int(env, "RATE_BUNDLES_PER_HOUR", 30),
        max_persistent_photos=_int(env, "MAX_PERSISTENT_PHOTOS", 0),
        photo_grace_minutes=_int(env, "PHOTO_GRACE_MINUTES", 60),
        bundle_days=_int(env, "BUNDLE_DAYS", 7, minimum=1),
        privacy=privacy,
        operator=operator,
        contact=contact,
        privacy_file=Path(privacy_file) if privacy_file else None,
    )

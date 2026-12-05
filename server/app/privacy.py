"""Privacy notice: markdown text with placeholders, served at /privacy.

The bundled texts (``privacy/privacy.{de,en}.md``) are a general
worst-case statement; ``SHOPPINGLIST_PRIVACY_FILE`` replaces both with one
file for all languages. Placeholders are filled once at startup, an unknown
one stops the server (a typo must not end up in front of users).

``hash`` covers every rendered variant: the app shows the notice again
whenever it changes.
"""

import hashlib
import logging
import re
from dataclasses import dataclass
from pathlib import Path

from .config import ENV_PREFIX, MAX_IMAGE_BYTES, ConfigError, Settings

log = logging.getLogger("shoppinglist")

BUNDLED_DIR = Path(__file__).parent / "privacy"
LANGS = ("de", "en")
DEFAULT_LANG = "en"
PLACEHOLDERS = (
    "OPERATOR", "CONTACT", "EMPTY_DAYS", "IDLE_DAYS", "MAX_PHOTO_MB", "API_URL",
    "MAX_PERSISTENT_PHOTOS", "PHOTO_GRACE_MINUTES", "BUNDLE_DAYS",
)
_PLACEHOLDER_RE = re.compile(r"\{\{\s*([^{}]*?)\s*\}\}")
# {{API_URL}} when SHOPPINGLIST_API_URL is unset.
_THIS_SERVER = {"de": "diesem Server", "en": "this server"}
# {{MAX_PERSISTENT_PHOTOS}} when the limit is 0.
_UNLIMITED = {"de": "unbegrenzt", "en": "unlimited"}


def _render(template: str, values: dict[str, str], source: str) -> str:
    unknown = sorted({m for m in _PLACEHOLDER_RE.findall(template) if m not in values})
    if unknown:
        raise ConfigError(
            f"unknown placeholder(s) in {source}: {', '.join(unknown)} "
            f"(known: {', '.join(PLACEHOLDERS)})"
        )
    return _PLACEHOLDER_RE.sub(lambda m: values[m.group(1)], template)


def _read(path: Path) -> str:
    try:
        return path.read_text(encoding="utf-8")
    except (OSError, UnicodeDecodeError) as e:
        raise ConfigError(f"{ENV_PREFIX}PRIVACY_FILE: cannot read {path}: {e}") from None


@dataclass(frozen=True)
class Privacy:
    texts: dict[str, str]
    hash: str

    @classmethod
    def load(cls, settings: Settings) -> "Privacy | None":
        """Render all variants; None when the notice is off."""
        if not settings.privacy:
            return None
        if settings.privacy_file:
            custom = _read(settings.privacy_file)
            templates = {lang: (custom, str(settings.privacy_file)) for lang in LANGS}
        else:
            templates = {}
            for lang in LANGS:
                path = BUNDLED_DIR / f"privacy.{lang}.md"
                templates[lang] = (path.read_text(encoding="utf-8"), path.name)
            if not (settings.cleanup_empty_days and settings.cleanup_idle_days):
                log.warning(
                    "a cleanup rule is disabled (0 days), but the bundled privacy "
                    "text promises deletion after inactivity - set %sPRIVACY_FILE",
                    ENV_PREFIX,
                )
        texts = {}
        for lang, (template, source) in templates.items():
            values = {
                "OPERATOR": settings.operator or "",
                "CONTACT": settings.contact or "",
                "EMPTY_DAYS": str(settings.cleanup_empty_days),
                "IDLE_DAYS": str(settings.cleanup_idle_days),
                "MAX_PHOTO_MB": str(MAX_IMAGE_BYTES // (1024 * 1024)),
                "API_URL": settings.api_url or _THIS_SERVER[lang],
                "MAX_PERSISTENT_PHOTOS": str(settings.max_persistent_photos or _UNLIMITED[lang]),
                "PHOTO_GRACE_MINUTES": str(settings.photo_grace_minutes),
                "BUNDLE_DAYS": str(settings.bundle_days),
            }
            texts[lang] = _render(template, values, source)
        digest = hashlib.sha256("\0".join(texts[lang] for lang in LANGS).encode()).hexdigest()
        return cls(texts=texts, hash=digest)

    def text(self, lang: str | None) -> str:
        return self.texts.get(lang or "", self.texts[DEFAULT_LANG])

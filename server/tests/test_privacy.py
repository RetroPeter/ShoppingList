import hashlib
import re

import pytest

from app.config import ConfigError
from app.privacy import PLACEHOLDERS, Privacy


def test_off_returns_none(make_settings):
    assert Privacy.load(make_settings({"SHOPPINGLIST_PRIVACY": "off"})) is None


@pytest.mark.parametrize("lang", ["de", "en"])
def test_bundled_text_filled(make_settings, lang):
    p = Privacy.load(make_settings({
        "SHOPPINGLIST_CLEANUP_EMPTY_DAYS": "31",
        "SHOPPINGLIST_CLEANUP_IDLE_DAYS": "91",
    }))
    text = p.text(lang)
    assert "{{" not in text and "}}" not in text
    assert "Jane Doe" in text
    assert "jane@example.org" in text
    assert "31" in text and "91" in text
    assert "10 MB" in text
    fallback = {"de": "diesem Server", "en": "this server"}[lang]
    assert fallback in text


@pytest.mark.parametrize("lang,words", [
    ("de", ["Art. 13", "Art. 6 Abs. 1 lit. b", "lit. f", "IP-Adresse", "Ende-zu-Ende",
            "Beschwerde", "Aufsichtsbehörde", "Code", "vergessen", "Metadaten", "Tracking"]),
    ("en", ["Art. 13", "Art. 6(1)(b)", "(f)", "IP address", "end-to-end",
            "complaint", "supervisory authority", "code", "forget", "metadata", "tracking"]),
])
def test_bundled_text_covers_the_required_points(make_settings, lang, words):
    text = Privacy.load(make_settings()).text(lang)
    for word in words:
        assert word in text, word


def test_bundled_files_use_every_placeholder():
    from app import privacy

    for lang in ("de", "en"):
        raw = (privacy.BUNDLED_DIR / f"privacy.{lang}.md").read_text(encoding="utf-8")
        assert set(re.findall(r"\{\{\s*(\w+)\s*\}\}", raw)) == set(PLACEHOLDERS)


@pytest.mark.parametrize("lang,unlimited", [("de", "unbegrenzt"), ("en", "unlimited")])
def test_photo_placeholders(make_settings, tmp_path, lang, unlimited):
    f = tmp_path / "privacy.md"
    f.write_text("max {{MAX_PERSISTENT_PHOTOS}}, grace {{PHOTO_GRACE_MINUTES}}", encoding="utf-8")
    p = Privacy.load(make_settings({"SHOPPINGLIST_PRIVACY_FILE": str(f)}))
    assert p.text(lang) == f"max {unlimited}, grace 60"
    p = Privacy.load(make_settings({
        "SHOPPINGLIST_PRIVACY_FILE": str(f),
        "SHOPPINGLIST_MAX_PERSISTENT_PHOTOS": "25",
        "SHOPPINGLIST_PHOTO_GRACE_MINUTES": "45",
    }))
    assert p.text(lang) == "max 25, grace 45"


@pytest.mark.parametrize("lang,words", [
    ("de", ["45 Minuten", "Gemerkte Fotos", "pro Liste: 25"]),
    ("en", ["45 minutes", "Remembered photos", "per list: 25"]),
])
def test_bundled_text_covers_photo_library(make_settings, lang, words):
    text = Privacy.load(make_settings({
        "SHOPPINGLIST_MAX_PERSISTENT_PHOTOS": "25",
        "SHOPPINGLIST_PHOTO_GRACE_MINUTES": "45",
    })).text(lang)
    for word in words:
        assert word in text, word


def test_api_url_is_used_when_set(make_settings):
    p = Privacy.load(make_settings({"SHOPPINGLIST_API_URL": "https://api.example.org/"}))
    assert "https://api.example.org" in p.text("de")
    assert "diesem Server" not in p.text("de")


def test_unknown_lang_falls_back_to_english(make_settings):
    p = Privacy.load(make_settings())
    assert p.text("fr") == p.text("en")
    assert p.text("de") != p.text("en")


def test_hash_over_all_variants(make_settings):
    p = Privacy.load(make_settings())
    assert re.fullmatch(r"[0-9a-f]{64}", p.hash)
    assert p.hash == Privacy.load(make_settings()).hash
    other = Privacy.load(make_settings({"SHOPPINGLIST_OPERATOR": "John Roe"}))
    assert other.hash != p.hash
    expected = hashlib.sha256(
        "\0".join(p.text(lang) for lang in ("de", "en")).encode()
    ).hexdigest()
    assert p.hash == expected


def test_custom_file_for_all_languages(make_settings, tmp_path):
    f = tmp_path / "privacy.md"
    f.write_text("# Privacy\n\nRun by {{OPERATOR}} ({{ CONTACT }}) on {{API_URL}}, "
                 "{{EMPTY_DAYS}}/{{IDLE_DAYS}} days, {{MAX_PHOTO_MB}} MB.\n", encoding="utf-8")
    p = Privacy.load(make_settings({"SHOPPINGLIST_PRIVACY_FILE": str(f)}))
    assert p.text("en") == ("# Privacy\n\nRun by Jane Doe (jane@example.org) on this server, "
                            "30/90 days, 10 MB.\n")
    assert p.text("de").startswith("# Privacy\n\nRun by Jane Doe (jane@example.org) on diesem Server")


def test_unknown_placeholder_fails(make_settings, tmp_path):
    f = tmp_path / "privacy.md"
    f.write_text("Hello {{OPERATOR}} and {{OPERATER}}", encoding="utf-8")
    with pytest.raises(ConfigError, match="OPERATER"):
        Privacy.load(make_settings({"SHOPPINGLIST_PRIVACY_FILE": str(f)}))


def test_missing_file_fails(make_settings, tmp_path):
    with pytest.raises(ConfigError, match="PRIVACY_FILE"):
        Privacy.load(make_settings({"SHOPPINGLIST_PRIVACY_FILE": str(tmp_path / "nope.md")}))


def test_bundle_days_placeholder(make_settings):
    p = Privacy.load(make_settings({"SHOPPINGLIST_BUNDLE_DAYS": "3"}))
    assert "3 Tage" in p.text("de") and "3 days" in p.text("en")

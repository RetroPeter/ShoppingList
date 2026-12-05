from pathlib import Path

import pytest

from app import config

BASE = {"SHOPPINGLIST_OPERATOR": "Jane Doe", "SHOPPINGLIST_CONTACT": "jane@example.org"}


def test_defaults():
    s = config.load(BASE)
    assert s.db_path == Path("/data/shoppinglist.db")
    assert s.images_dir == Path("/data/images")
    assert s.api_prefix == ""
    assert s.api_url is None and s.share_url is None
    assert s.long_poll_seconds == 25
    assert s.cleanup_interval_minutes == 60
    assert s.cleanup_empty_days == 30
    assert s.cleanup_idle_days == 90
    assert s.rate_create_per_hour == 10
    assert s.rate_create_per_day == 30
    assert s.rate_writes_per_minute == 120
    assert s.rate_photos_per_hour == 30
    assert s.rate_not_found_per_minute == 30
    assert s.max_persistent_photos == 0
    assert s.photo_grace_minutes == 60
    assert s.privacy is True
    assert s.operator == "Jane Doe" and s.contact == "jane@example.org"
    assert s.privacy_file is None


def test_all_values():
    s = config.load({
        "SHOPPINGLIST_DB": "/srv/x/list.db",
        "SHOPPINGLIST_IMAGES": "/srv/img",
        "SHOPPINGLIST_API_PREFIX": "/api/",
        "SHOPPINGLIST_API_URL": "https://api.example.org/",
        "SHOPPINGLIST_SHARE_URL": "https://share.example.org",
        "SHOPPINGLIST_LONG_POLL_SECONDS": "5",
        "SHOPPINGLIST_CLEANUP_INTERVAL_MINUTES": "1",
        "SHOPPINGLIST_CLEANUP_EMPTY_DAYS": "0",
        "SHOPPINGLIST_CLEANUP_IDLE_DAYS": "7",
        "SHOPPINGLIST_RATE_CREATE_PER_HOUR": "0",
        "SHOPPINGLIST_RATE_CREATE_PER_DAY": "1",
        "SHOPPINGLIST_RATE_WRITES_PER_MINUTE": "2",
        "SHOPPINGLIST_RATE_PHOTOS_PER_HOUR": "3",
        "SHOPPINGLIST_RATE_NOT_FOUND_PER_MINUTE": "4",
        "SHOPPINGLIST_MAX_PERSISTENT_PHOTOS": "50",
        "SHOPPINGLIST_PHOTO_GRACE_MINUTES": "0",
        "SHOPPINGLIST_PRIVACY": "OFF",
        "SHOPPINGLIST_PRIVACY_FILE": "/srv/privacy.md",
    })
    assert s.db_path == Path("/srv/x/list.db")
    assert s.images_dir == Path("/srv/img")
    assert s.api_prefix == "/api"
    assert s.api_url == "https://api.example.org"
    assert s.share_url == "https://share.example.org"
    assert (s.long_poll_seconds, s.cleanup_interval_minutes) == (5, 1)
    assert (s.cleanup_empty_days, s.cleanup_idle_days) == (0, 7)
    assert (
        s.rate_create_per_hour, s.rate_create_per_day, s.rate_writes_per_minute,
        s.rate_photos_per_hour, s.rate_not_found_per_minute,
    ) == (0, 1, 2, 3, 4)
    assert (s.max_persistent_photos, s.photo_grace_minutes) == (50, 0)
    assert s.privacy is False and s.operator is None and s.contact is None
    assert s.privacy_file == Path("/srv/privacy.md")


def test_images_default_follows_db():
    s = config.load({**BASE, "SHOPPINGLIST_DB": "/tmp/x/test.db"})
    assert s.images_dir == Path("/tmp/x/images")


@pytest.mark.parametrize("prefix,expected", [
    ("/", ""), ("", ""), ("api", "/api"), ("/a/b/", "/a/b"), ("//x//", "/x"),
])
def test_prefix_normalized(prefix, expected):
    assert config.load({**BASE, "SHOPPINGLIST_API_PREFIX": prefix}).api_prefix == expected


def test_empty_optional_values_unset():
    s = config.load({**BASE, "SHOPPINGLIST_API_URL": " ", "SHOPPINGLIST_SHARE_URL": "",
                     "SHOPPINGLIST_PRIVACY_FILE": ""})
    assert s.api_url is None and s.share_url is None and s.privacy_file is None


def test_settings_frozen():
    s = config.load(BASE)
    with pytest.raises(AttributeError):
        s.long_poll_seconds = 1


@pytest.mark.parametrize("missing", [
    {}, {"SHOPPINGLIST_OPERATOR": "x"}, {"SHOPPINGLIST_CONTACT": "x"},
    {"SHOPPINGLIST_OPERATOR": " ", "SHOPPINGLIST_CONTACT": "x"},
])
def test_privacy_on_requires_operator_and_contact(missing):
    with pytest.raises(config.ConfigError) as exc:
        config.load({"SHOPPINGLIST_PRIVACY": "on", **missing})
    msg = str(exc.value)
    assert "SHOPPINGLIST_OPERATOR" in msg
    assert "SHOPPINGLIST_CONTACT" in msg
    assert "SHOPPINGLIST_PRIVACY=off" in msg


def test_privacy_off_needs_nothing():
    assert config.load({"SHOPPINGLIST_PRIVACY": "off"}).privacy is False


def test_privacy_bad_value():
    with pytest.raises(config.ConfigError, match="SHOPPINGLIST_PRIVACY"):
        config.load({**BASE, "SHOPPINGLIST_PRIVACY": "yes"})


@pytest.mark.parametrize("name", [
    "SHOPPINGLIST_LONG_POLL_SECONDS",
    "SHOPPINGLIST_CLEANUP_INTERVAL_MINUTES",
    "SHOPPINGLIST_CLEANUP_EMPTY_DAYS",
    "SHOPPINGLIST_CLEANUP_IDLE_DAYS",
    "SHOPPINGLIST_RATE_CREATE_PER_HOUR",
    "SHOPPINGLIST_RATE_CREATE_PER_DAY",
    "SHOPPINGLIST_RATE_WRITES_PER_MINUTE",
    "SHOPPINGLIST_RATE_PHOTOS_PER_HOUR",
    "SHOPPINGLIST_RATE_NOT_FOUND_PER_MINUTE",
    "SHOPPINGLIST_MAX_PERSISTENT_PHOTOS",
    "SHOPPINGLIST_PHOTO_GRACE_MINUTES",
])
@pytest.mark.parametrize("value", ["abc", "1.5", "-1", "1 2"])
def test_bad_ints(name, value):
    with pytest.raises(config.ConfigError, match=name):
        config.load({**BASE, name: value})


@pytest.mark.parametrize("value", ["", "  "])
def test_empty_int_is_default(value):
    # Compose files pass ${VAR:-}: an empty value means "not set".
    env = {k: value for k in (
        "SHOPPINGLIST_LONG_POLL_SECONDS", "SHOPPINGLIST_CLEANUP_INTERVAL_MINUTES",
        "SHOPPINGLIST_CLEANUP_EMPTY_DAYS", "SHOPPINGLIST_RATE_CREATE_PER_HOUR",
    )}
    s = config.load({**BASE, **env})
    assert s.long_poll_seconds == 25
    assert s.cleanup_interval_minutes == 60
    assert s.cleanup_empty_days == 30
    assert s.rate_create_per_hour == 10


@pytest.mark.parametrize("name", [
    "SHOPPINGLIST_LONG_POLL_SECONDS", "SHOPPINGLIST_CLEANUP_INTERVAL_MINUTES",
])
def test_zero_not_allowed_where_it_has_no_off_meaning(name):
    with pytest.raises(config.ConfigError, match=name):
        config.load({**BASE, name: "0"})


def test_bundle_defaults_and_validation():
    s = config.load(BASE)
    assert s.bundle_days == 7 and s.rate_bundles_per_hour == 30
    assert config.load({**BASE, "SHOPPINGLIST_BUNDLE_DAYS": "2"}).bundle_days == 2
    with pytest.raises(config.ConfigError):
        config.load({**BASE, "SHOPPINGLIST_BUNDLE_DAYS": "0"})

"""Start script of the Home Assistant add-on.

Turns the add-on options (/data/options.json) into the SHOPPINGLIST_*
environment variables of the server and starts it exactly like the Docker
image does: one uvicorn worker, no access log, proxy headers.
"""

import json
import os
import sys

OPTIONS_FILE = "/data/options.json"
PREFIX = "SHOPPINGLIST_"


def build_env(options: dict) -> dict[str, str]:
    """Environment for the server; empty options stay unset."""
    env = {
        # Database and photos: the add-on's persistent folder (part of HA backups).
        PREFIX + "DB": "/data/shoppinglist.db",
        PREFIX + "PRIVACY": "on" if options.get("privacy_notice") else "off",
    }
    for option, name in (
        ("operator", "OPERATOR"),
        ("contact", "CONTACT"),
        ("api_url", "API_URL"),
        ("share_url", "SHARE_URL"),
    ):
        value = str(options.get(option) or "").strip()
        if value:
            env[PREFIX + name] = value
    allow = str(options.get("forwarded_allow_ips") or "").strip()
    if allow:
        env["FORWARDED_ALLOW_IPS"] = allow
    # Any other setting of the technical reference, as "SHOPPINGLIST_NAME=value".
    for line in options.get("extra_environment") or []:
        key, sep, value = str(line).partition("=")
        key = key.strip()
        if not sep or not key.startswith(PREFIX) or not key[len(PREFIX):]:
            raise SystemExit(f"extra_environment: expected {PREFIX}NAME=value, got {line!r}")
        env[key] = value.strip()
    return env


def main() -> None:
    try:
        with open(OPTIONS_FILE, encoding="utf-8") as f:
            options = json.load(f)
    except FileNotFoundError:
        options = {}
    os.environ.update(build_env(options))
    os.execvp(
        sys.executable,
        [
            sys.executable, "-m", "uvicorn", "app.main:app",
            "--host", "0.0.0.0", "--port", "8080",
            "--proxy-headers", "--no-access-log",
        ],
    )


if __name__ == "__main__":
    main()

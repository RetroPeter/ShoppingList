<img src="../../assets/logo.png" width="96" alt="ShoppingList logo">

# ShoppingList – Technical reference

Details on running and using the ShoppingList server, web client and command line client. All paths are relative to the `server/` folder. For a quick setup see the [main page](../../README.md).

## Overview

- **Self-hosted, multi-tenant:** there is no public default server - you
  run your own (Docker image below) and enter its URL in the app. Anyone
  who can reach it can create a list, no accounts. The server generates a
  secret **list code** per list; whoever knows the code has access to that
  list (read and write).
- **Sharing:** a share link `https://einkauf.example.org/#<code>` opens a
  browser client with a confirmed list invitation and an action to open the
  link in the Android or iOS app. The code sits after `#`, so it is never sent with the page request.
- **Sync:** on app start/reconnect every client fetches the full list
  (`GET /list`); while apps are open, a long-polling request
  (`GET /events`) waits and every change shows up on all clients
  immediately. No notifications, no external message bus.
- **Data:** FastAPI + SQLite (WAL), photos as files next to the database.
  Photos can be remembered per list and are suggested again when adding.
  Inactive lists are deleted automatically.

```
Mobile app ── HTTPS ──> reverse proxy ──> FastAPI server <── HTTPS ── slist (CLI)
(long polling /events)                    (SQLite + photos)
```

## Browser client

Open your server address, for example `https://einkauf.example.org/`. It
already contains the backend address: the Android and iOS apps and `slist` use the same base
URL, without an added `/api` suffix. The existing `SHOPPINGLIST_API_PREFIX`
is supported, including frontend files and installation scope.

Invitation pages offer opening the link in the Android or iOS app before
browser onboarding or joining. Normal requests have a 40-second deadline; event requests allow
at least 40 seconds and 15 seconds beyond the server's configured long-poll
hold. Reconnecting refreshes server/privacy/word metadata and preserves
open input dialogs.

The responsive German/English client supports multiple saved lists on this
server, adding/editing/checking/removing items, bulk input, shared ordering,
word suggestions, an emoji picker, sharing/copy/QR codes, photos and a
remembered-photo library, undo for individual removal and library actions,
and the operator's privacy notice. Leaving a list only forgets it locally.
Names, membership codes, active selection and preferences live in browser
storage, separated by origin and server path. Clearing browser/site data
forgets them; keep an invitation link to rejoin. The displayed author name
is not an authenticated account.

The frontend uses its own server only, with no CORS configuration. A link
to another server opens that server's web app after a user action. TLS
trust is controlled by the browser; Android/CLI fingerprint pinning is not
available in JavaScript. Plain HTTP can serve the live client, but PWA
installation, service workers, clipboard and native sharing depend on a
secure context and browser support. Use trusted HTTPS for normal deployment.

Installation as a PWA is optional. Only public shell files are cached;
private lists, photos and API responses are excluded. Saving changes needs
a network connection; there is no offline write queue. An available update
is applied explicitly after saving/closing open dialogs. Photo selection
and camera availability depend on the device. Images are decoded, oriented,
scaled and re-encoded to JPEG before upload, removing original metadata.
Unsupported formats produce an error; JPEG and PNG provide a fallback.

### Local development and checks

Node.js 22.12+ and Python 3.10+ are needed to build/test locally. The
production container includes the frontend build and needs no Node runtime.
From the `server/` folder:

```sh
python3 -m venv .venv
.venv/bin/pip install -r requirements-dev.txt
npm ci --prefix web
npm run build --prefix web
SHOPPINGLIST_PRIVACY=off SHOPPINGLIST_DB=/tmp/shoppinglist-dev.db \
  .venv/bin/python -m uvicorn app.main:app --port 8081 --no-access-log
```

Open `http://localhost:8081/`. Rebuild after frontend edits. Without a web
build the root returns a clear 503 page; the API and CLI remain available.

```sh
npm test --prefix web
npm run build --prefix web
.venv/bin/python -m pytest -q
cd web
npx playwright install --with-deps chromium webkit
WEB_TEST_PYTHON="../.venv/bin/python" npm run e2e
```

For browser tests, prefer an absolute `WEB_TEST_PYTHON` path when the
interpreter is outside the repository. The test launcher creates temporary
databases, disables rate limits, binds loopback on ports 8087–8089 and
cleans up its data on shutdown. Browser tests use Chromium and WebKit;
a real iPhone camera/installation check is still needed before a stable
release. `web/package-lock.json` fixes frontend dependencies. The Unicode
emoji catalog and license are bundled in `web/public/emoji/`; grocery emoji
assignment remains entirely server-side.

## Lists and codes

- `POST /lists {"name": "Familie"}` creates a list and answers with its
  code, e.g. `7kq2-m9xd-4tzb-c1ve-8wha-p0rn-g6`: 128 random bits in
  Crockford Base32, grouped by 4. Spelling does not matter: case, dashes
  and spaces are ignored, `o`/`i`/`l` count as `0`/`1`.
- The server stores only the SHA-256 of the code. It cannot show a lost
  code, and a database leak exposes no list.
- Every list request carries the code in the header
  `X-ShoppingList-List: <code>` – never in a URL path or query, which
  proxies tend to log. An unknown or invalid code gives
  `404 {"detail":"list_not_found"}`.
- `DELETE /list` removes a list with all items and photos for everyone
  (the apps offer it as "Leave and delete list"); leaving a list without
  deleting only forgets the code. Unused lists are also removed after
  inactivity (see [Cleanup](#cleanup)). Renaming is open to every member.
- `POST /bundles` and `GET /bundle` put several lists behind one token
  (see [API](#api)); share links carry it in the fragment (`#b<token>`),
  never in a URL path or query.

### Share links

Link = `<share base>/#<code>`. The share base is `SHOPPINGLIST_SHARE_URL`
(announced in `GET /info`), else the API URL itself.

`GET /` opens the integrated web client. It reads the invitation code from
`location.hash` and asks before joining. The same link works with the Android and iOS
apps and the CLI. The explicit open-in-app action uses
`shoppinglist://join?api=<API URL>#<code>`. Browser API requests always use
the current origin and path, even when `SHOPPINGLIST_API_URL` names another
public host. A separate share host must proxy the complete application,
including assets and API routes. No resources are fetched from third parties.

A pasted link (app "Join" field, `slist join`) is resolved like this: the
link without the fragment (and without a query) is the base;
`GET <base>/info` tells the `api_url`. If it has none, or `/info` is not
there (404, not reachable, no JSON), the base itself is the API.
A bundle link (fragment `#b<token>`, several lists) is refused: join those in the app or browser client.

### Moving items between lists

The Android and iOS apps and the integrated browser client include a list selector in the item
editor. The current list is selected initially. Choosing another saved list
changes Save to Move; text edits and the move commit together. The active list
stays selected and the success message offers Undo. Text and photo entries
retain their author, timestamp and completed state. A duplicate in the target
blocks the move, including completed text duplicates, without merging entries.
Only lists on the same server are supported. Existing lists on other
servers appear disabled as destinations. Servers must include the transfer
endpoints.

Photos are copied into the destination list. The source photo library and
other items using the original photo remain unchanged. The remember checkbox
applies to the destination photo when moving. Undo restores the source item;
a copied photo reused by another target item stays available there.

The server stores short-lived idempotency/undo receipts, keeps
old item contents for one hour and removes expired receipts in its normal
cleanup cycle. Undo rejects intervening changes rather than overwriting them.

## Bulk mode

`Tomaten, Käse, Milch` (also `;` or newlines) creates 3 items:

- 🍅 Tomaten
- 🧀 Käse
- 🥛 Milch

Emoji assignment runs centrally on the server (`app/emojis.py`): an emoji typed
anywhere in the text wins (first one; it is taken out of the text). Otherwise: exact
word incl. plural/stem and missing umlauts, per word, compound words (`Kirschtomaten`
→ 🍅), unambiguous typos (`Tomateb` → 🍅, words from 5 letters), and category fallbacks
(`Whisky` → 🥃). German and English words are known (`Beer` → 🍺,
`Cherry tomatoes` → 🍅); compound words are matched for German only.
Unrecognized items stay without an emoji.

Duplicates are case-insensitive per list (full Unicode case folding:
`Käse` = `KÄSE`); re-adding a checked-off item brings it back.

## Photos and remembered photos

- A photo item is an item with a photo (`POST /photos`, raw JPEG, max
  10 MB). The server takes the image as it comes – it only checks the size
  and the JPEG signature. Clients send no metadata: the app re-encodes
  every photo (1600 px, JPEG 85, rotation baked into the pixels), `slist`
  strips the metadata and keeps only the EXIF orientation.
- Right after the upload the app sends a thumbnail (longest side 256 px,
  JPEG 75, max 200 KB) with `PUT /photos/{id}/thumb`.
  `GET /images/{name}?size=thumb` serves it, or the full image as long as
  there is none (e.g. photos from `slist`).
- **Remembered photos** form the list's library (`photos` in `GET /list`,
  newest first): upload with `persist=true` or `PATCH /items/{id}
  {"persist": true}`. A remembered photo needs a text – it becomes the
  photo's label, with the item's emoji in front (`🦄 Käse`), so a typed
  emoji survives reuse. `POST /items {"photo_id": …}` adds another item with a
  photo of the list (suggestions, undo); renaming a remembered photo
  (`PATCH /photos/{id}`) renames every item that uses it;
  `DELETE /photos/{id}` removes it from the library, the items keep it.
- `SHOPPINGLIST_MAX_PERSISTENT_PHOTOS` limits the library per list (`0` =
  unlimited). An upload with `persist=true` over the limit still creates
  the item, just not remembered, and answers `photo_limit_reached: true`;
  remembering an existing item over the limit gives `409 photo_limit`.
- A photo that is neither remembered nor used by an item (item deleted,
  done items cleared, photo removed from the library) is *orphaned*: it
  stays for `SHOPPINGLIST_PHOTO_GRACE_MINUTES` (default 60) so undo can
  re-add it with `POST /items {"photo_id": …}`, then the
  [cleanup](#cleanup) deletes it with its files. Afterwards the re-add
  gets `404 photo not found`.

## Running the server

> **Exactly one server process.** Run uvicorn with a single worker (the
> image does). Long-poll wake-ups, rate limits and the cleanup task are
> in-process state; a second worker would miss changes of the first and
> have its own limits. Changes made outside the server (e.g. manual
> `sqlite3`) show up on clients only after the next long-poll timeout.

### Docker, prebuilt image

See the [quick start](../../README.md#quick-start). Update with
`docker compose pull && docker compose up -d`. Pin a version with
`TAG=1.0.0` in `.env`.

### Docker, local build

In `server/`:

```bash
cp .env.example .env        # set operator + contact (or SHOPPINGLIST_PRIVACY=off)
mkdir -p data && sudo chown 65532:65532 data
docker compose up -d --build
```

Listens on port 8080. SQLite file and photos: `./data/` (volume). The
image runs `uvicorn --proxy-headers --no-access-log`: no access log, so
client IPs never end up in the container logs.

**Container hardening.** The image is built `FROM scratch`
(`container/rootfs.sh`): it holds only the Python interpreter, the
standard library, the installed packages, the app and the shared libraries
they link against - no shell, no package manager, no setuid binaries. The
server runs as the unprivileged uid/gid 65532, so the data directory must
belong to it (`chown 65532:65532 data`; otherwise the server stops at
start and says so). The compose files add a read-only root file system
(`/tmp` as tmpfs), drop all capabilities and set `no-new-privileges`.
Debugging without a shell: `docker compose exec shoppinglist python3 -c …`.

### Without Docker

```bash
python3 -m venv .venv && .venv/bin/pip install -r requirements.txt
npm ci --prefix web
npm run build --prefix web
SHOPPINGLIST_DB=/tmp/shoppinglist.db SHOPPINGLIST_PRIVACY=off \
  .venv/bin/uvicorn app.main:app --port 8080 --no-access-log
```

Tests: `.venv/bin/pip install -r requirements-dev.txt && .venv/bin/pytest -q`.

### Reverse proxy

Put a TLS reverse proxy in front. Example with two hosts,
`einkauf.example.org` (API and browser client) and `liste.example.org`
(share links and browser client), both as a whole to the same container with prefix `/`:

```
# .env
SHOPPINGLIST_API_URL=https://einkauf.example.org
SHOPPINGLIST_SHARE_URL=https://liste.example.org
# FORWARDED_ALLOW_IPS: the compose default 127.0.0.1,::1,172.16.0.0/12 fits
```

Caddy (per the caddyserver.com docs): TLS automatic;
access logs only with the `log` directive; `reverse_proxy` has no read,
write or response-header timeout by default and the server no write
timeout, so the 25 s long poll passes; `X-Forwarded-For` is set by
default:

```
einkauf.example.org, liste.example.org {
	reverse_proxy 127.0.0.1:8080
}
```

nginx:

```nginx
server {
    listen 443 ssl;
    server_name einkauf.example.org liste.example.org;
    # ssl_certificate ...;
    access_log off;                   # or document your logging in the privacy text
    client_max_body_size 11m;         # photos: max. 10 MB
    location / {
        proxy_pass http://127.0.0.1:8080;
        proxy_set_header Host $host;
        proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
        proxy_set_header X-Forwarded-Proto $scheme;
        proxy_read_timeout 60s;       # > SHOPPINGLIST_LONG_POLL_SECONDS (25 s)
        proxy_buffering off;
    }
}
```

Rules: the proxy read timeout must be longer than
`SHOPPINGLIST_LONG_POLL_SECONDS`; the proxy must send `X-Forwarded-For`,
and `FORWARDED_ALLOW_IPS` must name the proxy's address as seen by the
container. Otherwise all clients share the rate limits of the proxy
address. The compose files default to `127.0.0.1,::1,172.16.0.0/12`:
a proxy on the host reaches the published port from the Docker bridge
gateway (e.g. `172.17.0.1`), a proxy container comes from its Docker
network – both inside Docker's default pool `172.16.0.0/12`. Clients that
connect directly from outside keep their real source address (Docker
forwards published ports by DNAT), so they are not in that range and
cannot fake `X-Forwarded-For`. Change the value if your Docker networks
use another range, and see the note below on userland proxying. If the
proxy or the hoster logs IP addresses, say so in your own privacy text.

Note: when Docker forwards a connection through its userland proxy
(connections to the published port from the host itself, or IPv6 without
ip6tables), the container sees the bridge gateway as source. With a host
proxy it is therefore best to publish the port on localhost only
(`127.0.0.1:8080:8080` in `ports:`), so nothing but the proxy can connect.

A single host works too: leave both URLs unset, the share links then use
the API URL. With a sub path (`https://example.org/einkauf/` →
container), set `SHOPPINGLIST_API_PREFIX=/einkauf`.

## Upgrades and backups

When an upgrade changes the database schema, the server first writes a
copy of the database to the data directory as
`<db>.schema<N>-<UTC timestamp>.db` (`N` is the old schema version) and
refuses to start if that copy cannot be written. The server never deletes
these copies. Photos (`images/`) are not part of them.

To downgrade, stop the server, move the copy back to the place of the
database (and remove its `-wal` and `-shm` files), then start the old
version.

## Configuration

| Variable | Default | Meaning |
|---|---|---|
| `SHOPPINGLIST_DB` | `/data/shoppinglist.db` | SQLite file |
| `SHOPPINGLIST_IMAGES` | `<db dir>/images` | Photo directory (`<list id>/<name>.jpg`, thumbnail `<list id>/<name>.thumb.jpg`) |
| `SHOPPINGLIST_API_PREFIX` | `/` | Path prefix of all endpoints (e.g. `/api`) |
| `SHOPPINGLIST_API_URL` | *(unset)* | Public API URL; needed when the share host differs from the API host |
| `SHOPPINGLIST_SHARE_URL` | *(unset)* | Base of share links; unset = the API URL |
| `SHOPPINGLIST_LONG_POLL_SECONDS` | `25` | Max hold time of `/events` (below the proxy timeout) |
| `SHOPPINGLIST_CLEANUP_INTERVAL_MINUTES` | `60` | How often inactive lists are deleted (also once at start) |
| `SHOPPINGLIST_CLEANUP_EMPTY_DAYS` | `30` | Delete lists without items after this many days without access (`0` = never) |
| `SHOPPINGLIST_CLEANUP_IDLE_DAYS` | `90` | Delete lists with items after this many days without access (`0` = never) |
| `SHOPPINGLIST_RATE_CREATE_PER_HOUR` | `10` | New lists per IP and hour |
| `SHOPPINGLIST_RATE_CREATE_PER_DAY` | `30` | New lists per IP and day |
| `SHOPPINGLIST_RATE_WRITES_PER_MINUTE` | `120` | Writes (POST/PATCH/DELETE) per list and minute |
| `SHOPPINGLIST_RATE_PHOTOS_PER_HOUR` | `30` | Photo uploads per list and hour |
| `SHOPPINGLIST_RATE_NOT_FOUND_PER_MINUTE` | `30` | `list_not_found` answers per IP and minute |
| `SHOPPINGLIST_RATE_BUNDLES_PER_HOUR` | `30` | Share bundles created per IP and hour |
| `SHOPPINGLIST_MAX_PERSISTENT_PHOTOS` | `0` | Remembered photos per list (`0` = unlimited) |
| `SHOPPINGLIST_PHOTO_GRACE_MINUTES` | `60` | How long an orphaned photo stays (for undo) before the cleanup deletes it |
| `SHOPPINGLIST_BUNDLE_DAYS` | `7` | Days a share bundle link stays valid |
| `SHOPPINGLIST_PRIVACY` | `on` | `off`: no privacy notice (`/info` → `privacy: null`, `/privacy` 404) |
| `SHOPPINGLIST_OPERATOR` | – | Name of whoever runs the server; **required** when privacy is on |
| `SHOPPINGLIST_CONTACT` | – | Contact (e-mail, address); **required** when privacy is on |
| `SHOPPINGLIST_PRIVACY_FILE` | *(unset)* | Own markdown privacy text (all languages) instead of the bundled one |
| `FORWARDED_ALLOW_IPS` | `127.0.0.1,::1` (compose: `127.0.0.1,::1,172.16.0.0/12`) | uvicorn: proxies trusted for `X-Forwarded-For` |

All values are checked at startup; an invalid one stops the server with a
message. Empty values count as unset (the compose files pass every
variable as `${VAR:-}`).

## Privacy

With `SHOPPINGLIST_PRIVACY=on` (default) the server serves a privacy
notice (Art. 13 GDPR) at `GET /privacy?lang=de|en` as markdown, and its
hash in `GET /info`; the app shows it on first use and again whenever the
hash changes (information, not consent). The server does not start
without `SHOPPINGLIST_OPERATOR` and `SHOPPINGLIST_CONTACT`.

The bundled texts (`app/privacy/privacy.de.md`, `privacy.en.md`) are a
general worst-case statement: controller and contact, purpose, legal bases
Art. 6(1)(b) and (f), the data (IP address in RAM only for rate limiting,
list name, item texts, author names, photos), no accounts/tracking/
analytics/third parties except the hoster, stored unencrypted with TLS in
transit (no end-to-end encryption), anyone with the code can read and
change the list, remembered photos and how long deleted photos stay,
deletion after inactivity, data subject rights and the right to
complain. Replace them with `SHOPPINGLIST_PRIVACY_FILE` when
your setup differs, e.g. your proxy logs IPs or you disabled a cleanup
rule. Placeholders: `{{OPERATOR}}`, `{{CONTACT}}`, `{{EMPTY_DAYS}}`,
`{{IDLE_DAYS}}`, `{{MAX_PHOTO_MB}}`, `{{API_URL}}` (falls back to "this
server"), `{{MAX_PERSISTENT_PHOTOS}}` (`0` → "unlimited"),
`{{PHOTO_GRACE_MINUTES}}`, `{{BUNDLE_DAYS}}`; an unknown placeholder stops the server.

What the server itself does for privacy: no access log, IPs only in RAM
(rate-limit buckets, IPv6 per /64), only code hashes in the database, the
code never in URL paths or queries (share links use fragments), no external
resources in the browser client, no API docs page (Swagger would load from a CDN).

## Cleanup

A background task in the server deletes inactive lists, once at start and
then every `SHOPPINGLIST_CLEANUP_INTERVAL_MINUTES`:

- a list without items (checked-off items count as items) whose last access
  is older than `SHOPPINGLIST_CLEANUP_EMPTY_DAYS` (30),
- a list with items whose last access is older than
  `SHOPPINGLIST_CLEANUP_IDLE_DAYS` (90).

Every list request counts as access (stored at most once per hour). The
rows go in one transaction, then the list's photo directory; waiting
clients get `404 list_not_found`. Expired share bundles
(`SHOPPINGLIST_BUNDLE_DAYS`) are deleted in the same run.

The same task deletes orphaned photos (neither remembered nor used by an
item) older than `SHOPPINGLIST_PHOTO_GRACE_MINUTES`: rows first, then
image and thumbnail. Deleting an item never removes files directly, so a
deleted photo stays up to the grace time plus one cleanup interval. Only
the numbers of deleted lists and photos are logged.

## Rate limits

In-memory token buckets (never written to disk or logs), `0` disables a
limit. Over the limit the server answers `429 {"detail":"rate_limited"}`
with `Retry-After`. Creating lists is limited per IP (hour and day),
share bundles per IP and hour (`SHOPPINGLIST_RATE_BUNDLES_PER_HOUR`,
default 30), writes and photo uploads per list, `list_not_found` and
`bundle_not_found` answers per IP in one shared bucket (over that limit a
miss gets 429 instead of 404; requests with a valid code or token are
never affected, so a client with a stale code cannot lock out others behind
the same NAT). IPv6 addresses count per /64.

## API

All paths are relative to the API URL (`SHOPPINGLIST_API_PREFIX`). ✔ =
needs the header `X-ShoppingList-List: <code>`; without it or with an
unknown code: `404 {"detail":"list_not_found"}`.

| Method | Path | Code | Description |
|---|---|---|---|
| `GET` | `/` | – | Integrated browser client and share invitations (HTML) |
| `GET` | `/healthz` | – | `{ok: true}` |
| `GET` | `/info` | – | `{version, api_url, share_url, privacy, words_hash}`; `privacy` = `{hash}` or `null`, URLs `null` when unset; `words_hash` changes with the word list |
| `GET` | `/words` | – | `{hash, words}` with `words` = `[{word, emoji}]`: every word the emoji mapping knows, in display form (`Passierte Tomaten`, `Tomato paste`) – for autocompletion; the emoji of an item is still set by the server |
| `GET` | `/privacy?lang=de\|en` | – | Privacy notice, `text/markdown` (without `lang`: by `Accept-Language`); 404 when disabled |
| `POST` | `/bundles` | – | Body `{"codes": [<code>, ...]}` (2–20 existing lists, no list header) → `201 {token}`; `422 {"detail":"bundle_size"}`, `404 {"detail":"list_not_found"}` for an unknown code |
| `GET` | `/bundle` | – | Header `X-ShoppingList-Bundle: <token>` → `{lists: [{code, name}]}` for the lists that still exist; else `404 {"detail":"bundle_not_found"}` |
| `POST` | `/lists` | – | Body `{"name":"Familie"}` (1–60 chars) → `201 {code, name}` |
| `GET` | `/list` | ✔ | `{name, items, photos, revision}`; item = `{id, text, emoji, created_at, author, done, photo}` with `photo` = `{id, name, thumb}` or `null`; `photos` = remembered photos `{id, name, label, thumb, created_at}`, newest first |
| `PATCH` | `/list` | ✔ | Body `{"name":"Urlaub"}` → `{name, revision}` (rename, for everyone) |
| `DELETE` | `/list` | ✔ | Deletes the whole list with all items and photos, for everyone who has its code; cannot be undone → `{ok}`. Open clients then get 404 `list_not_found` |
| `POST` | `/items` | ✔ | Body `{"text":"Tomaten, Käse, Milch", "author":"Anna"}` (`author` optional, max 40 chars) → bulk split, emoji, duplicates skipped. `{created, skipped, revision}`. With `"photo_id"`: exactly one item with that photo of this list (text as given, default: the photo's label resolved like typed text, so its emoji wins; 404 `photo not found`) |
| `PATCH` | `/items/{id}` | ✔ | Body `{"text":"Gurken"}`, `{"done":true}` and/or `{"persist":true\|false}` → the item (emoji re-looked-up, `author` stays); 409 if the text exists. `persist` (photo items only, else 400): remember the photo with the item's emoji + text as label (400 without text, 409 `photo_limit` over the limit) / remove it from the library |
| `POST` | `/items/{id}/move` | ✔ | Body `{"after": <item id>}` or `{"after": null}` / `{}` (to the top) → `{ok, revision}`: shared order of the list; new items go to the end, a checked-off item added again keeps its place; 404 for an unknown item, 400 for `after` = itself |
| `POST` | `/items/{id}/transfer` | ✔ | Source code in the normal header, destination code in `X-ShoppingList-Target-List`; body `{operation_id, expected: <item snapshot>, text?, persist?}`. Moves and edits atomically, preserves item ID/author/done/time and copies photos. Returns `{operation_id,item,revision,target_revision}`. Same operation ID retries return the original result; duplicates or concurrent edits return 409 without changing either list. |
| `POST` | `/items/{id}/transfer/undo` | ✔ | Same source/destination headers; body `{operation_id}`. Restores original contents and source position if the moved item has not changed. Idempotent within the one-hour undo window; returns `{ok:true}`. |
| `DELETE` | `/items/{id}` | ✔ | Remove item → `{ok, revision}`; its photo is orphaned when nothing else uses it |
| `DELETE` | `/items?done=true` | ✔ | Remove all checked-off items (`done=true` is mandatory) → `{ok, removed, revision}` |
| `POST` | `/photos?text=<caption>&author=<name>&persist=true\|false` | ✔ | Raw JPEG body (`Content-Type: image/jpeg`, max 10 MB) → photo item: `{created, skipped, revision, photo_limit_reached}`; `persist=true` needs a caption (400) |
| `PUT` | `/photos/{id}/thumb` | ✔ | Raw JPEG thumbnail (max 200 KB) → `{ok, revision}`; 404 `photo not found` (unknown or orphaned photo); 409 if it has one |
| `PATCH` | `/photos/{id}` | ✔ | Body `{"label":"Käse"}` (1–200 chars) → `{photo, revision}`; the label is resolved like item text (typed emoji wins, else the automatic one) and stored as emoji + text (`🧀 Käse`); every item with this photo gets that text and emoji; remembered photos only (else 404) |
| `DELETE` | `/photos/{id}` | ✔ | Remove from the library → `{ok, revision}`; items keep the photo; remembered photos only (else 404) |
| `GET` | `/images/{name}?size=full\|thumb` | ✔ | Photo file (JPEG) of this list; `thumb` = the thumbnail, or the full image while there is none |
| `GET` | `/events?since=<rev>` | ✔ | Long poll: `{revision}` as soon as it is `> since`, else after the timeout; 404 when the list was deleted |

Every change bumps the list's monotonic `revision` – that is the entire
sync contract. Items and photos of another list are never reachable
(404). Every change counts against the write rate limit, `POST /photos`
also against the photo limit.

## Command line client (`cli/slist`)

A single Python file (3.10+, standard library only) for working with a
list from a desktop/laptop:

```bash
install -m 755 cli/slist ~/.local/bin/slist
slist config --author Jan
slist --url https://einkauf.example.org new Familie   # create a list on your server
slist join 'https://liste.example.org/#7kq2-m9xd-…'      # or join one (the link names the server)
```

`new` and `join` store the server URL and the list code in
`~/.config/shoppinglist/config.json` (mode 0600 – the code is the key to
the list). `--url` / `--code` / `--author` or `SLIST_URL` / `SLIST_CODE` /
`SLIST_AUTHOR` override the file. There is no default server: `new` needs
a URL from one of these, `join` takes it from the link.

| Command | Effect |
|---|---|
| `slist new NAME` | Create a list, store its code, print link + code |
| `slist join LINK\|CODE` | Join by share link (resolved as described in [Share links](#share-links)) or by code (on the configured server) |
| `slist share` | Print the share link and the code |
| `slist rename NAME` | Rename the list (for everyone) |
| `slist leave [-y]` | Forget the list code (the list stays on the server) |
| `slist` / `slist ls [-a]` | Show open items (`-a`: also the done ones) |
| `slist add Tomaten "rote Paprika" "Käse, Milch"` | One item per argument, commas/semicolons split too; `slist add -` reads stdin |
| `slist done milch tom` / `slist undo milch` | Check off / uncheck |
| `slist edit paprika gelbe Paprika` | Rename an item |
| `slist rm brot` / `slist clear [-y]` | Delete an item / all done items |
| `slist photo rezept.jpg Lasagne [--keep]` | Photo item (JPEG, max 10 MB, not scaled). Metadata (EXIF incl. GPS, XMP, ICC, comments, appended previews) is removed before the upload, only the orientation stays; the pixel data is sent unchanged. `--keep` remembers the photo (needs a caption) |
| `slist photos` | Remembered photos: id, label, number of items using each |
| `slist img lasagne [-o file]` | Download an item's photo |
| `slist watch [-a]` | Live view, redraws on every change (long polling) |
| `slist config [--url U] [--code C] [--author A]` | Show or store settings (`''` removes a value) |
| `slist config --trust-cert HOST:PORT=FINGERPRINT` / `--untrust-cert HOST:PORT` | Trust / forget a server certificate (see below) |

Items are given by id (shown by `slist ls`) or by text: an exact match wins,
otherwise a unique match at the start of a word (`tom` → Tomaten). `--json`
prints the raw API answers, e.g. for scripts. A `list_not_found` answer
means the list was removed after inactivity or the code is wrong.

Self-signed certificates are trusted on first use, as in the app: when the
system does not trust a server's certificate, `slist` shows its SHA-256
fingerprint and asks; compare it with
`openssl x509 -in cert.pem -noout -fingerprint -sha256` on the server.
The answer "y" stores the fingerprint under `certs` in the config file
(`"host:port": "AA:BB:…"`), and from then on exactly that certificate is
accepted for that host and port. A changed certificate asks again with a
warning. Without a terminal (scripts, cron) `slist` refuses and prints the
`slist config --trust-cert HOST:PORT=FINGERPRINT` command that stores the pin.

## CI/CD (GitHub Actions)

- `.github/workflows/tests.yml` runs the web unit tests, the build, pytest
  and the Playwright browser tests on every push to `main` and every pull
  request.
- `.github/workflows/docker.yml` builds the image (linux/amd64 and
  linux/arm64) and pushes it to `ghcr.io/retropeter/shoppinglist`:

| Trigger | Image tags |
|---|---|
| Push to `main` | `:edge` |
| Stable tag `vX.Y.Z` | `:X.Y.Z` + `:latest` |
| Pre-release tag `vX.Y.Z-alpha.N` / `-beta.N` | `:X.Y.Z-alpha.N` (no `:latest`) |

- `.github/workflows/homeassistant.yml` builds the Home Assistant add-on image
  (linux/amd64 and linux/aarch64) and pushes it to
  `ghcr.io/retropeter/shoppinglist-addon` for a release tag `vX.Y.Z`. `X.Y.Z`
  must match `version` in `homeassistant/config.yaml`.
- `.github/workflows/android.yml` builds the signed APK for a release tag
  `vX.Y.Z` into a draft release `android-vX.Y.Z` (see `APK/README.md`).

Release: publish a GitHub release with a new tag `vX.Y.Z` (or
`git tag v1.0.0 && git push origin v1.0.0`). That one tag builds the server
image, the add-on image and the signed APK. Keep all versions in step first:
`server/app/version.py`, `server/cli/slist`, `homeassistant/config.yaml` (+
`CHANGELOG.md`), `APK/app/version.properties`, iOS `MARKETING_VERSION`. The first time, set the
package to **public** under GitHub → your profile → Packages →
shoppinglist and shoppinglist-addon → Package settings, otherwise `docker pull`
and the Home Assistant install need a login.

License: [AGPL-3.0-or-later](../../LICENSE), additional terms in [NOTICE.md](../../NOTICE.md).

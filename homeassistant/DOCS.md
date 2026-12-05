# ShoppingList

A simple, self-hosted shopping list. No ads, no data collection, 100% private.

This add-on runs the same server as the Docker image: the web client, the API for the Android and iOS apps, and the database.

## Setup

1. Install and start the add-on.
2. Open the web client with **Open Web UI**, or go to `http://<home-assistant-address>:8080`.
3. In the apps, enter that address as the server.

For use away from home, put the add-on behind a reverse proxy with HTTPS (for example the Nginx Proxy Manager add-on) and enter the public address under **Public address**.

## Options

| Option | Meaning |
|---|---|
| Show privacy notice | Only for a public server. Needs operator and contact. Leave off for family and friends. |
| Operator name, Contact | Shown in the privacy notice. |
| Public address | Only if the apps should use another address than the one you open. |
| Share link address | Only if share links should point to another address. |
| Trusted proxies | Reverse proxies whose `X-Forwarded-For` header is trusted. Default as in the Docker setup. |
| Additional settings | Any other setting of the [technical reference](https://github.com/RetroPeter/Shoppinglist/blob/main/server/docs/REFERENCE.md), one per line as `SHOPPINGLIST_NAME=value`. |

## Data and backups

The database and photos are stored in the add-on's data folder and are part of every Home Assistant backup (the add-on is stopped briefly while the backup runs, so the database stays consistent).

## Support

[github.com/RetroPeter/Shoppinglist/issues](https://github.com/RetroPeter/Shoppinglist/issues)

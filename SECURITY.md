# Security

## What is protected, and where

| Where | Protection |
|---|---|
| **On the phone (Android / iOS apps)** | The offline copy of your lists and the saved list codes are encrypted with **AES-256-GCM**. The key lives in the device's secure storage (Android Keystore / iOS Keychain) and never leaves the phone. |
| **In the browser (web client)** | List codes are kept in the browser's local storage, unencrypted. Use a device you trust. |
| **In transit** | Only protected if you serve the server over **HTTPS**. Plain `http://` is readable by anybody on the network path. The Android and iOS apps therefore refuse `http://` for anything but local-network addresses. |
| **On the server** | The database and the photos are stored **unencrypted** on the server's disk. List codes are stored only as SHA-256 hashes, but item texts, list names and photos are plain data. |

In short: the apps encrypt what they keep on the phone. They do **not** end-to-end encrypt your lists towards the server. Whoever runs the server can technically read the contents. This is why the project is self-hosted: you are the operator, so keep your server safe.

## If you run a server

- Always put it behind **HTTPS** (reverse proxy such as Caddy or nginx), and publish port 8080 on `127.0.0.1` only.
- Keep the container image or add-on **up to date**.
- Restrict access to the host (firewall, no open admin ports, strong SSH setup).
- Use **disk encryption** on the machine that holds the `/data` volume and encrypt your backups.
- Anybody who knows a list code can read and change that list. Share codes and links only with people you trust.
- Set `FORWARDED_ALLOW_IPS` to your reverse proxy only. The default also trusts Docker's address range.

## Reporting a vulnerability

Please do not open a public issue for a security problem. Use GitHub's private reporting: **Security → Report a vulnerability** in this repository (https://github.com/RetroPeter/Shoppinglist/security/advisories/new). Include what you found, how to reproduce it and the affected version. You will get an answer as soon as possible.

<p align="center">
  <img src="../assets/logo.png" width="96" alt="ShoppingList logo">
</p>

<h1 align="center">ShoppingList for Android</h1>

<p align="center"><b>A simple, self-hosted shopping list. No ads, no data collection, 100% private.</b></p>

---

Android app for your own [ShoppingList server](https://github.com/RetroPeter/Shoppinglist). No Google services, no accounts, no notifications; it needs Android 8.0 (API 26) or newer.

## Install

1. Get the app from the Google Play Store (free; store link: see the main project page, release coming soon). Or build it yourself, see [Build from source](#build-from-source).
2. Start the app, enter the address of your server (e.g. `list.example.org` or `192.168.1.10:8080`) and your name, then create or join a list.

There is no public default server: you run the server yourself, see the [quick start](https://github.com/RetroPeter/Shoppinglist#quick-start).

## Features

- Add, edit (pencil), check off and remove items, swipe gestures (left = delete, right = edit; can be switched off in the settings; the gear at the top right holds the settings); photo items and remembered photos
- Live sync: every change shows up on all phones immediately (long polling)
- Works offline: check off, add, edit, delete and reorder items, rename the list and take photos without a connection. Changes and photos are kept in an encrypted local copy (Android Keystore, AES-256-GCM, excluded from backups) and synced automatically once the server is reachable again
- Works without a server: “Use without a server” keeps lists on the phone only; once a server is set in the settings, they can be moved there with all items and photos (the app asks first)
- The codes of your lists are stored encrypted on the phone too (Android Keystore, AES-256-GCM)
- Several lists, switch from the title; move items between lists, with undo
- Share by link, QR code or code, or several lists with one bundle link
- Automatic emojis, word suggestions while typing, emoji picker with search
- Drag items into your own order, shared with everyone on the list
- Material 3 design in the ShoppingList green (same look as the iOS app), dark mode, English and German

## Usage

**First start:** enter your name (shown under the items you add) and the address of your server. Without `http://` or `https://` the app tries `https://` first and falls back to `http://` only for addresses on your local network (`192.168.x.x`, `10.x.x.x`, `*.local`, single-label names and similar); every other server needs `https://`. Opening a share link fills the address in.

**Share links** look like `https://list.example.org/#<code>` and open the server's web page, where you can join in the browser or choose "Open in Android app" (`shoppinglist://join?api=…#<code>`). The app asks before joining and shows which server the link points to.

**Self-signed certificates:** if Android does not trust the server's certificate, the app shows its SHA-256 fingerprint and asks whether to trust exactly this certificate (compare with `openssl x509 -in cert.pem -noout -fingerprint -sha256`). It is pinned for that `host:port`. If it changes later, the app warns and asks again.

**Multiple lists:** tap the list name at the top left to switch, create a new list or join one. *Leave list* only forgets the list on this phone; *Leave and delete list* also deletes it on the server for everyone (cannot be undone).

**Move an item:** tap the pencil, choose another list under *List* and confirm with *Move*. *Undo* restores the previous state. Both lists must be on the same server.

**Photos:** *Add* → *Camera* or *Gallery*. Photos are scaled to 1600 px and uploaded without metadata (no location). Tick *Remember photo* and give it a caption to keep it in the list's library.

**Privacy notice:** if the server has one (`SHOPPINGLIST_PRIVACY=on`), the app shows it on first start and whenever it changes.

## Build from source

Requirements: JDK 17 and the Android SDK with `platforms;android-37.0` and `build-tools;37.0.0`.

```bash
cd APK
./gradlew :app:assembleDebug :app:lintDebug :app:testDebugUnitTest
# APK: app/build/outputs/apk/debug/app-debug.apk
```

Or open the `APK` folder in Android Studio.

## Build from source

The source code is open (AGPL v3 or later). With Android Studio (Hedgehog or newer, JDK 17) open the folder `APK/` and run the `app` module, or build a debug APK on the command line:

```bash
cd APK
./gradlew assembleDebug        # app/build/outputs/apk/debug/
```

Building it yourself is fully allowed. Please do not publish a modified version under the name or logo "ShoppingList" (see [NOTICE.md](../NOTICE.md)).

## Releases (maintainers)

Publish a release with a tag `vX.Y.Z` (pre-releases: `v1.0.0-alpha.1`); the same tag also builds the server and add-on images. The workflow `.github/workflows/android.yml` then runs the tests, builds a minified release APK, signs it, and attaches `ShoppingList-<version>.apk` plus `SHA256SUMS` to a **draft** GitHub release `android-vX.Y.Z` (visible to maintainers only). Upload the APK or bundle to the Play Console from there; the store version is sold, so the release is not public.

```bash
git tag v1.0.0 && git push origin v1.0.0
```

Signing needs four repository secrets (**Settings → Secrets and variables → Actions**):

| Secret | Value |
|---|---|
| `ANDROID_KEYSTORE_BASE64` | Release keystore, base64-encoded (`base64 -w0 release.jks`) |
| `ANDROID_KEYSTORE_PASSWORD` | Keystore password |
| `ANDROID_KEY_ALIAS` | Key alias |
| `ANDROID_KEY_PASSWORD` | Key password |

Create the keystore once and keep it safe: updates must be signed with the same key.

```bash
keytool -genkeypair -v -keystore release.jks -alias release -keyalg RSA -keysize 4096 -validity 36500
```

## License

GNU AGPL v3 or later, see [../LICENSE](../LICENSE) and [../NOTICE.md](../NOTICE.md). Third-party components: [../THIRD_PARTY_NOTICES.md](../THIRD_PARTY_NOTICES.md).

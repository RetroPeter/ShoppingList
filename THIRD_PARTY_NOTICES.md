# Third-party notices

The ShoppingList apps use the following open-source components. Each stays
under its own license; they are not covered by the AGPL license of this
repository. Make these notices available to users in the store listing
or inside the app (for example a screen "Open-source licenses"), as the
Apache License 2.0 requires that its text and notices travel with the
binary.

## Android

| Component | License |
|---|---|
| AndroidX (Activity, Lifecycle, ExifInterface), Jetpack Compose, Material 3 | Apache License 2.0 |
| Kotlin standard library, kotlinx.serialization, kotlinx.coroutines | Apache License 2.0 |
| Ktor client (core, OkHttp engine, content negotiation, kotlinx.serialization) | Apache License 2.0 |
| OkHttp and Okio (pulled in by Ktor) | Apache License 2.0 |
| Reorderable (sh.calvin.reorderable) | Apache License 2.0 |
| ZXing core (QR codes) | Apache License 2.0 |
| Emoji catalog `emoji.json`, generated from Unicode data and CLDR annotations | Unicode License v3 (text in `APK/app/src/main/assets/emoji/LICENSE.txt`) |

Apache License 2.0: https://www.apache.org/licenses/LICENSE-2.0

## iOS

No third-party libraries. The app uses Apple's system frameworks (SwiftUI,
Foundation, CryptoKit, Security, Network, PhotosUI, AVFoundation).

## Before each release

Check the dependency list again (`./gradlew app:dependencies`) for new
libraries or license changes, especially transitive ones. The app is AGPL v3 or
later: Apache 2.0, MIT, BSD and similar licenses are fine; a dependency under
a license that is incompatible with the AGPL (for example GPL v2 only) must not be added.

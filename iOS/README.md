# ShoppingList for iOS

Native iOS app (SwiftUI, iOS 17+) for your own [ShoppingList server](https://github.com/RetroPeter/Shoppinglist).

**Status:** App Store release coming soon (free; the store link is on the main project page). The source code is open (AGPL v3 or later), you can also build the app yourself, see below.

## Features

- Items as cards: tap to check off, pencil to edit, trash to delete, ≡ to drag into your own order (shared with everyone on the list); swipe gestures can be switched off in the settings
- Several lists on one server, switch between them in the app; *Leave and delete list* removes a list for everyone (cannot be undone)
- Join with a code, a share link, or a `shoppinglist://` link (opens the app directly)
- Share several lists at once with one bundle link
- Live sync: changes appear on all devices immediately
- Photos from camera or library (stripped of location data), remembered photos
- Emoji picker and word suggestions while typing
- Works offline: check off, add, edit, delete and reorder items, rename the list and take photos without a connection. Changes and photos are kept in an encrypted local cache and synced automatically once the server is reachable again
- Works without a server: “Use without a server” keeps lists on the iPhone only; once a server is set in the settings, they can be moved there with all items and photos (the app asks first)
- Language follows the device: German on German-language devices (also Austria and Switzerland), English everywhere else. The app is called Einkaufsliste in German and ShoppingList otherwise
- Free: no ads, no tracking, no in-app purchases

## Build and run

1. Open `ShoppingList.xcodeproj` in Xcode 15 or newer.
2. Select the target **ShoppingList** → *Signing & Capabilities* → choose your team and, if needed, change the bundle identifier (`com.retropeter.shoppinglist`) to your own.
3. Run on your iPhone or the simulator. With a free Apple ID the app runs on your own device, but must be reinstalled from Xcode every 7 days; the App Store version has no such limit.

On the first screen enter the address of your server (for example `https://list.example.org`) and create or join a list. Plain `http://` is accepted only for servers in your home network (`http://192.168.x.x:8080`, `*.local` and similar), every other server needs `https://`; iOS asks once for local network access.

## Notes

- The app only talks to the server you enter. There is no default server.
- A server address from a share link is only adopted while no list is joined yet; to switch servers, leave all lists first (Settings → Leave list).

## License

GNU AGPL v3 or later, see [../LICENSE](../LICENSE) and [../NOTICE.md](../NOTICE.md). Please do not publish a modified version under the name or logo "ShoppingList" / "Einkaufsliste". There are no third-party libraries, see [../THIRD_PARTY_NOTICES.md](../THIRD_PARTY_NOTICES.md).

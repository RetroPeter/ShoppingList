import Foundation

/// Localized text for plain `String` values (SwiftUI literals localize themselves).
/// The German text is the key; Localizable.strings holds the translations.
func loc(_ key: String) -> String {
    NSLocalizedString(key, comment: "")
}

func loc(_ key: String, _ args: CVarArg...) -> String {
    String(format: NSLocalizedString(key, comment: ""), arguments: args)
}

extension String {
    var trimmed: String { trimmingCharacters(in: .whitespacesAndNewlines) }
}

struct Membership: Codable, Identifiable, Hashable {
    let code: String
    var name: String
    /// Kept only on this device (no server). Optional: older saved lists and server answers lack it.
    var local: Bool? = nil
    var id: String { code }
    var isLocal: Bool { local == true }
}

struct CreatedList: Decodable {
    let code: String
    let name: String
}

struct ListData: Decodable {
    var name: String
    var items: [ShoppingItem]
    var photos: [RememberedPhoto]?
    var revision: Int
}

struct ItemPhoto: Codable, Hashable {
    let id: Int
    let name: String
    let thumb: Bool
}

struct ShoppingItem: Identifiable, Codable, Hashable {
    let id: Int
    var text: String
    var emoji: String?
    var createdAt: Int?
    var author: String?
    var done: Bool
    var photo: ItemPhoto?
}

struct RememberedPhoto: Identifiable, Codable, Hashable {
    let id: Int
    let name: String
    let label: String
    let thumb: Bool
    let createdAt: Int?
}

/// POST /items: the items that were created (duplicates of open items are skipped).
struct AddResponse: Decodable {
    let created: [ShoppingItem]
    let skipped: Int?
    let revision: Int?
}

struct PhotoCreated: Decodable {
    let created: [ShoppingItem]
    let revision: Int
    let photoLimitReached: Bool?
}

struct EventsResponse: Decodable {
    let revision: Int
}

struct APIInfo: Decodable {
    let version: String?
    let apiUrl: String?
    let shareUrl: String?
    let wordsHash: String?
}

struct Word: Decodable, Hashable, Identifiable {
    let word: String
    let emoji: String?
    var id: String { word }
}

struct WordsResponse: Decodable {
    let hash: String
    let words: [Word]
}

struct BundleResponse: Decodable {
    let lists: [Membership]
}

struct BundleToken: Decodable {
    let token: String
}

struct BundleLinks {
    let web: String
    let app: String
}

struct EmojiEntry: Decodable, Identifiable, Hashable {
    let e: String
    let g: String
    let en: String
    let de: String
    let k: String
    var id: String { e }
}

struct EmojiCatalog: Decodable {
    let emojis: [EmojiEntry]
}

struct APIErrorBody: Decodable {
    let detail: String?
}

import Foundation

/// Lists kept only on this device: changes are applied at once instead of being sent.
enum LocalLists {
    /// Stands in for the server address of a list without server (offline cache key).
    static let server = "local:"

    static func newCode() -> String { UUID().uuidString.lowercased() }

    /// `ops` applied to `snapshot`. New items and photos get their final
    /// (positive) ids, so a local list never shows temporary ones.
    static func commit(_ snapshot: OfflineSnapshot, _ ops: [PendingOp]) -> OfflineSnapshot {
        var state = PendingLogic.apply(snapshot, ops)
        var next = max(0, (state.items.map(\.id) + state.items.compactMap { $0.photo?.id } + state.photos.map(\.id)).max() ?? 0)
        // Items and photos draw from one counter, so one map serves both.
        var ids: [Int: Int] = [:]
        func finalId(_ id: Int) -> Int {
            guard PendingLogic.isTemp(id) else { return id }
            if let known = ids[id] { return known }
            next += 1
            ids[id] = next
            return next
        }
        state.items = state.items.map { item in
            ShoppingItem(
                id: finalId(item.id), text: item.text, emoji: item.emoji, createdAt: item.createdAt,
                author: item.author, done: item.done,
                photo: item.photo.map { ItemPhoto(id: finalId($0.id), name: $0.name, thumb: $0.thumb) }
            )
        }
        state.photos = state.photos.map {
            RememberedPhoto(id: finalId($0.id), name: $0.name, label: $0.label, thumb: $0.thumb, createdAt: $0.createdAt)
        }
        return state
    }

    /// Operations that rebuild `snapshot` on a server, like changes made
    /// offline: the items in their order, then remembered photos no item
    /// uses. `newId` hands out temporary ids. A photo used by several items
    /// is uploaded once.
    static func recreate(_ snapshot: OfflineSnapshot, newId: () -> Int) -> [PendingOp] {
        let remembered = Set(snapshot.photos.map(\.id))
        var uploaded: [Int: Int] = [:]
        var ops: [PendingOp] = snapshot.items.map { item in
            let author = item.author ?? ""
            let text = [item.emoji, item.text].compactMap { $0 }.joined(separator: " ")
            guard let photo = item.photo else {
                // shortcut: a text with commas is split by the server like typed text; only an edit can produce one.
                return .add(clientId: newId(), text: text, author: author, done: item.done)
            }
            if let sent = uploaded[photo.id] {
                return .addWithPhoto(clientId: newId(), photo: ItemPhoto(id: sent, name: photo.name, thumb: photo.thumb), author: author, done: item.done)
            }
            let temp = newId()
            uploaded[photo.id] = temp
            return .addPhoto(
                clientId: newId(), photo: ItemPhoto(id: temp, name: photo.name, thumb: photo.thumb), text: text,
                author: author, remember: remembered.contains(photo.id), done: item.done, removed: false
            )
        }
        for photo in snapshot.photos where uploaded[photo.id] == nil {
            ops.append(.addPhoto(
                clientId: newId(), photo: ItemPhoto(id: newId(), name: photo.name, thumb: photo.thumb), text: photo.label,
                author: "", remember: true, done: false, removed: true
            ))
        }
        return ops
    }
}

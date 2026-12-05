import Foundation

/// Sends queued changes of one list to its server. Each change returns how
/// the rest of the queue has to change: the sent change goes, and later
/// changes take the ids the server gave to new items and photos.
struct OfflineSync {
    let client: APIClient
    /// Offline cache key of the list (server address and code).
    let server: String
    let code: String

    struct Sent {
        var update: ([PendingOp]) -> [PendingOp]
        var photoLimit = false
    }

    func send(_ op: PendingOp) async throws -> Sent {
        let without: ([PendingOp]) -> [PendingOp] = { ops in ops.filter { $0 != op } }
        switch op {
        case .add(let clientId, let text, let author, let done):
            let response = try await client.addItems(text, author: author)
            return Sent(update: { confirmed(without($0), clientId: clientId, created: response.created.first, done: done) })
        case .addWithPhoto(let clientId, let photo, let author, let done):
            let response = try await client.addPhotoItem(photoID: photo.id, author: author)
            return Sent(update: { confirmed(without($0), clientId: clientId, created: response.created.first, done: done) })
        case .addPhoto(let clientId, let photo, let text, let author, let remember, let done, let removed):
            return try await sendPhoto(op, clientId: clientId, photo: photo, text: text, author: author,
                                       remember: remember, done: done, removed: removed)
        case .setDone(let id, let done):
            try await client.setDone(itemID: id, done: done)
        case .edit(let id, let text):
            try await client.editText(itemID: id, text: text)
        case .delete(let id):
            try await client.deleteItem(itemID: id)
        case .clearDone:
            try await client.clearDoneItems()
        case .move(let id, let after):
            try await client.moveItem(itemID: id, after: after)
        case .rename(let name):
            try await client.renameList(name)
        case .forget(let photoId):
            try await client.forgetPhoto(photoID: photoId)
        }
        return Sent(update: without)
    }

    /// Uploads the photo and its thumbnail (not fatal: without one the
    /// server serves the full image); the cached copy takes the server's name.
    private func sendPhoto(
        _ op: PendingOp, clientId: Int, photo: ItemPhoto, text: String, author: String,
        remember: Bool, done: Bool, removed: Bool
    ) async throws -> Sent {
        guard let jpeg = OfflineStore.photo(server: server, code: code, name: photo.name, thumb: false) else {
            // The photo is gone from this device: nothing to send.
            throw AppError.server("photo_missing")
        }
        let result = try await client.uploadPhoto(jpeg, text: text, author: author, persist: remember)
        let created = result.created.first
        guard let created, let uploaded = created.photo else {
            return Sent(update: { $0.filter { $0 != op } }, photoLimit: result.photoLimitReached == true)
        }
        var thumb = uploaded.thumb
        if !thumb, let small = OfflineStore.photo(server: server, code: code, name: photo.name, thumb: true) {
            thumb = (try? await client.putThumb(photoID: uploaded.id, jpeg: small)) != nil
        }
        OfflineStore.renamePhoto(from: photo.name, to: uploaded.name, server: server, code: code)
        let real = ItemPhoto(id: uploaded.id, name: uploaded.name, thumb: thumb)
        if removed {
            try? await client.deleteItem(itemID: created.id)
        }
        return Sent(
            update: { ops in
                let rest = confirmed(ops.filter { $0 != op }, clientId: clientId, created: removed ? nil : created, done: done)
                return PendingLogic.remapPhoto(rest, from: photo.id, to: real)
            },
            photoLimit: result.photoLimitReached == true
        )
    }

    /// The add of `clientId` is on the server: later changes use the real id;
    /// a duplicate the server skipped takes its changes with it.
    private func confirmed(_ ops: [PendingOp], clientId: Int, created: ShoppingItem?, done: Bool) -> [PendingOp] {
        guard let created else { return PendingLogic.dropping(ops, id: clientId) }
        var result = PendingLogic.remap(ops, from: clientId, to: created.id)
        if done && !created.done {
            result.insert(.setDone(id: created.id, done: true), at: 0)
        }
        return result
    }
}

import Foundation
import Network
import SwiftUI
import UIKit

@MainActor
final class AppModel: ObservableObject {
    @Published var serverAddress: String = UserDefaults.standard.string(forKey: "serverAddress") ?? ""
    @Published private(set) var memberships: [Membership] = []
    @Published private(set) var activeCode: String?
    @Published var listName = ""
    /// What the user sees: the last server state with the pending changes on top.
    @Published var items: [ShoppingItem] = []
    @Published private(set) var isOffline = false
    @Published private(set) var pendingCount = 0
    @Published var rememberedPhotos: [RememberedPhoto] = []
    @Published var revision = 0
    @Published var isLoaded = false
    @Published var isBusy = false
    @Published var errorMessage: String?
    @Published var authorName: String = UserDefaults.standard.string(forKey: "authorName") ?? ""
    @Published var words: [Word] = []
    @Published var emojiCatalog: [EmojiEntry] = []
    @Published var emojiCatalogFailed = false
    /// Lists kept only on this device, offered for a move to the server; nil = no question open.
    @Published var uploadOffer: [Membership]?
    @Published private(set) var isUploading = false

    private var publicAPI: URL?
    private var publicShare: URL?
    private var wordsHash: String?
    private var pollingTask: Task<Void, Never>?
    private let imageCache = NSCache<NSString, UIImage>()

    // Offline buffer: last known state (a local list itself) and the changes on top
    private var baseName = ""
    private var baseItems: [ShoppingItem] = []
    private var basePhotos: [RememberedPhoto] = []
    private var pendingOps: [PendingOp] = []
    private var nextTempId = -1
    private var isFlushing = false
    private var inFlightAddId: Int?
    private let pathMonitor = NWPathMonitor()

    var hasLists: Bool { !memberships.isEmpty }
    var openItems: [ShoppingItem] { items.filter { !$0.done } }
    var doneItems: [ShoppingItem] { items.filter { $0.done } }
    var activeMembership: Membership? { memberships.first { $0.code == activeCode } }
    /// The open list lives only on this device.
    var isLocal: Bool { activeMembership?.isLocal == true }
    /// A server was chosen (typed addresses count once a list was created or joined there).
    var hasServer: Bool { !(UserDefaults.standard.string(forKey: "serverAddress") ?? "").isEmpty }
    private var trimmedAuthor: String { authorName.trimmed }

    init() {
        if let json = KeychainStore.read(account: "memberships"),
           let data = json.data(using: .utf8),
           let saved = try? JSONDecoder().decode([Membership].self, from: data) {
            memberships = saved
        }
        let stored = UserDefaults.standard.string(forKey: "activeCode")
        activeCode = memberships.first(where: { $0.code == stored })?.code ?? memberships.first?.code
        showMembershipName()
        if activeCode != nil {
            loadCache()
            Task { await connect() }
        }
        pathMonitor.pathUpdateHandler = { [weak self] path in
            // Bind self strongly only for this call: no retain cycle, and no
            // captured var inside the Task.
            guard path.status == .satisfied, let self else { return }
            Task { @MainActor in self.connectionAvailable() }
        }
        pathMonitor.start(queue: DispatchQueue(label: "ShoppingList.network"))
    }

    // MARK: - Offline buffer

    /// Cache key of a list: its server, or the stand-in for lists without one.
    private func cacheServer(for code: String) -> String? {
        if memberships.first(where: { $0.code == code })?.isLocal == true { return LocalLists.server }
        return try? normalizedServerURL().absoluteString
    }

    private var cacheServer: String? { activeCode.flatMap(cacheServer(for:)) }

    private var baseSnapshot: OfflineSnapshot {
        OfflineSnapshot(name: baseName, items: baseItems, photos: basePhotos, revision: revision)
    }

    private func applyOverlay() {
        let view = PendingLogic.apply(baseSnapshot, pendingOps)
        items = view.items
        rememberedPhotos = view.photos
        listName = view.name
        pendingCount = pendingOps.count
    }

    /// Before the list is loaded, its title comes from the saved membership.
    private func showMembershipName() {
        baseName = activeMembership?.name ?? ""
        listName = baseName
    }

    private func saveCache() {
        guard let code = activeCode, let server = cacheServer else { return }
        OfflineStore.save(OfflineState(snapshot: isLoaded ? baseSnapshot : nil, ops: pendingOps), server: server, code: code)
    }

    /// Shows the last known state of the active list right away.
    private func loadCache() {
        guard let code = activeCode, let server = cacheServer,
              let state = OfflineStore.load(server: server, code: code) else { return }
        pendingOps = state.ops
        nextTempId = min(-1, PendingLogic.lowestTempId(state.ops) - 1)
        if let snapshot = state.snapshot {
            baseName = snapshot.name
            baseItems = snapshot.items
            basePhotos = snapshot.photos
            revision = snapshot.revision
            isLoaded = true
        }
        // Not on every change: a removed photo may still be shown while the list is open.
        OfflineStore.keepPhotos(PendingLogic.photoNames(state.snapshot, state.ops), server: server, code: code)
        applyOverlay()
    }

    private func resetListState() {
        pollingTask?.cancel()
        pollingTask = nil
        baseItems = []
        basePhotos = []
        pendingOps = []
        nextTempId = -1
        items = []
        rememberedPhotos = []
        revision = 0
        isLoaded = false
        isOffline = false
        pendingCount = 0
    }

    private func allocTempId() -> Int {
        defer { nextTempId -= 1 }
        return nextTempId
    }

    /// A change made here: kept on the device at once, sent as soon as the
    /// server answers (a local list has no server: the change is just kept).
    private func enqueue(_ change: ([PendingOp]) -> [PendingOp]) {
        guard activeCode != nil, !isUploading else { return }
        pendingOps = change(pendingOps)
        if isLocal {
            let committed = LocalLists.commit(baseSnapshot, pendingOps)
            baseName = committed.name
            baseItems = committed.items
            basePhotos = committed.photos
            pendingOps = []
            isLoaded = true
        }
        applyOverlay()
        saveCache()
    }

    /// After a local change: send it right away when connected, otherwise it stays queued.
    private func syncAfterChange() async {
        do {
            try await refresh()
        } catch {
            report(error)
        }
    }

    private func report(_ error: Error) {
        switch SyncFailure.of(error) {
        case .cancelled: return
        case .offline: return // the offline banner tells
        case .listGone, .other: errorMessage = friendlyMessage(error)
        }
    }

    private func connectionAvailable() {
        guard activeCode != nil, isOffline || !pendingOps.isEmpty else { return }
        Task {
            try? await refresh()
            if publicAPI == nil { await loadMetadata() }
        }
    }

    /// The app came back to the foreground.
    func appBecameActive() {
        guard activeCode != nil else { return }
        Task { try? await refresh() }
    }

    /// Sends the queued changes to the server, oldest first.
    private func flush(_ client: APIClient, code: String) async throws {
        guard !isFlushing, let server = cacheServer else { return }
        isFlushing = true
        defer { isFlushing = false; inFlightAddId = nil }
        let sync = OfflineSync(client: client, server: server, code: code)
        var dropped = 0
        var photoLimit = false
        while code == activeCode, let op = pendingOps.first {
            inFlightAddId = PendingLogic.addedId(op)
            do {
                let sent = try await sync.send(op)
                guard code == activeCode else { return }
                pendingOps = sent.update(pendingOps)
                photoLimit = photoLimit || sent.photoLimit
            } catch {
                switch SyncFailure.of(error) {
                case .offline, .cancelled, .listGone:
                    throw error
                case .other:
                    // The server refuses this change: retrying will not help.
                    guard code == activeCode else { return }
                    pendingOps.removeAll { $0 == op }
                    if case .delete = op {} else { dropped += 1 }
                }
            }
            inFlightAddId = nil
            applyOverlay()
            saveCache()
        }
        if dropped > 0 {
            errorMessage = dropped == 1
                ? loc("1 Änderung konnte nicht übernommen werden.")
                : loc("%lld Änderungen konnten nicht übernommen werden.", dropped)
        } else if photoLimit {
            errorMessage = AppError.friendly("photo_limit")
        }
    }

    // MARK: - Server address

    static func normalize(_ raw: String) throws -> URL {
        let trimmed = raw.trimmed
        guard !trimmed.isEmpty else { throw AppError.invalidURL }
        let withScheme = trimmed.contains("://") ? trimmed : "https://" + trimmed
        guard let url = URL(string: withScheme), let base = Links.cleanBase(url) else {
            throw AppError.invalidURL
        }
        return base
    }

    func normalizedServerURL() throws -> URL {
        try Self.normalize(serverAddress)
    }

    private func current() throws -> APIClient {
        guard let code = activeCode else { throw AppError.message(loc("Keine Liste ausgewählt.")) }
        return APIClient(baseURL: try normalizedServerURL(), listCode: code)
    }

    private func adopt(server: URL) {
        let hadServer = hasServer
        if server.absoluteString != (try? normalizedServerURL().absoluteString) {
            publicAPI = nil
            publicShare = nil
            wordsHash = nil
            words = []
        }
        serverAddress = server.absoluteString
        UserDefaults.standard.set(serverAddress, forKey: "serverAddress")
        // A server for the first time: the lists kept on this device may move there (asks first).
        let local = memberships.filter(\.isLocal)
        if !hadServer && !local.isEmpty { uploadOffer = local }
    }

    /// Server for a new list: a link's server only counts while no list is joined yet.
    private func server(for requested: URL?) throws -> URL {
        let currentServer = try? normalizedServerURL()
        if let requested {
            if !memberships.contains(where: { !$0.isLocal }) { return requested }
            if let currentServer, currentServer.absoluteString == requested.absoluteString {
                return currentServer
            }
            let host = requested.host ?? requested.absoluteString
            throw AppError.message(
                loc("Dieser Link gehört zu einem anderen Server (%@). Verlasse zuerst alle Listen auf dem aktuellen Server.", host)
            )
        }
        guard let currentServer else { throw AppError.invalidURL }
        return currentServer
    }

    /// A web link may use a different address than the API: /info tells which.
    private func resolveServer(_ linkBase: URL) async -> URL {
        if let currentServer = try? normalizedServerURL() {
            if currentServer.absoluteString == linkBase.absoluteString { return currentServer }
            if let publicShare, publicShare.absoluteString == linkBase.absoluteString { return currentServer }
        }
        if let info = try? await APIClient(baseURL: linkBase).info(),
           let api = info.apiUrl.flatMap({ URL(string: $0) }).flatMap({ Links.cleanBase($0) }) {
            return api
        }
        return linkBase
    }

    // MARK: - Memberships

    private func persist() {
        if memberships.isEmpty {
            KeychainStore.delete(account: "memberships")
            UserDefaults.standard.removeObject(forKey: "activeCode")
            return
        }
        if let data = try? JSONEncoder().encode(memberships),
           let json = String(data: data, encoding: .utf8) {
            try? KeychainStore.save(json, account: "memberships")
        }
        UserDefaults.standard.set(activeCode, forKey: "activeCode")
    }

    private func addMemberships(_ new: [Membership], activate: String?) {
        for entry in new {
            let code = Links.normalizeCode(entry.code) ?? entry.code
            if let index = memberships.firstIndex(where: { $0.code == code }) {
                memberships[index].name = entry.name
            } else {
                memberships.append(Membership(code: code, name: entry.name, local: entry.local))
            }
        }
        if let activate {
            let code = Links.normalizeCode(activate) ?? activate
            if code != activeCode {
                resetListState()
            }
            activeCode = code
            showMembershipName()
        }
        persist()
    }

    func select(_ code: String) {
        guard code != activeCode, memberships.contains(where: { $0.code == code }) else { return }
        resetListState()
        activeCode = code
        persist()
        showMembershipName()
        loadCache()
        Task {
            do { try await refresh() } catch { report(error); if isOffline { isLoaded = true } }
        }
    }

    func leave(_ code: String) {
        if let server = cacheServer(for: code) { OfflineStore.delete(server: server, code: code) }
        memberships.removeAll { $0.code == code }
        if memberships.isEmpty {
            disconnect()
            return
        }
        if code == activeCode {
            activeCode = nil
            select(memberships[0].code)
        } else {
            persist()
        }
    }

    func disconnect() {
        OfflineStore.deleteAll()
        resetListState()
        memberships = []
        activeCode = nil
        persist()
        listName = ""
    }

    // MARK: - Connecting

    private func connect() async {
        do {
            try await refresh()
            await loadMetadata()
        } catch {
            if SyncFailure.of(error) == .offline {
                isLoaded = true // show the cached list (or an empty one) with the offline banner
            } else {
                report(error)
            }
        }
    }

    func loadMetadata() async {
        guard let base = try? normalizedServerURL() else { return }
        let client = APIClient(baseURL: base)
        guard let info = try? await client.info() else { return }
        publicAPI = info.apiUrl.flatMap { URL(string: $0) }.flatMap { Links.cleanBase($0) }
        publicShare = info.shareUrl.flatMap { URL(string: $0) }.flatMap { Links.cleanBase($0) }
        if info.wordsHash != wordsHash, let response = try? await client.words() {
            words = response.words
            wordsHash = response.hash
        }
    }

    func loadEmojiCatalog() async {
        guard emojiCatalog.isEmpty, let base = try? normalizedServerURL() else { return }
        do {
            emojiCatalog = try await APIClient(baseURL: base).emojiCatalog()
            emojiCatalogFailed = false
        } catch {
            emojiCatalogFailed = true
        }
    }

    func createList(name: String) async {
        await perform {
            let url = try self.server(for: nil)
            let created = try await APIClient(baseURL: url).createList(name: name.trimmed)
            self.adopt(server: url)
            self.addMemberships([Membership(code: created.code, name: created.name)], activate: created.code)
            try await self.refresh()
            await self.loadMetadata()
        }
    }

    /// Code, share link, bundle link or shoppinglist:// link.
    func join(input: String) async {
        await perform {
            guard let target = Links.parse(input) else {
                throw AppError.message(loc("Das sieht weder nach einem Listen-Code noch nach einem Einladungslink aus."))
            }
            var requested = target.server
            if let linkBase = requested, !target.isAPI {
                requested = await self.resolveServer(linkBase)
            }
            let url = try self.server(for: requested)
            var added: [Membership] = []
            switch target.kind {
            case .list(let code):
                let data = try await APIClient(baseURL: url, listCode: code).fetchList()
                added = [Membership(code: code, name: data.name)]
            case .bundle(let token):
                added = try await APIClient(baseURL: url).fetchBundle(token: token)
            }
            self.adopt(server: url)
            self.addMemberships(added, activate: added.first?.code)
            try await self.refresh()
            await self.loadMetadata()
        }
    }

    func refresh() async throws {
        guard let code = activeCode else { return }
        // A local list has nobody to ask: the saved copy is the list.
        guard !isLocal else {
            isLoaded = true
            return
        }
        let client = APIClient(baseURL: try normalizedServerURL(), listCode: code)
        let data: ListData
        do {
            try await flush(client, code: code)
            data = try await client.fetchList()
        } catch {
            if code == activeCode && SyncFailure.of(error) == .offline {
                isOffline = true
                if pollingTask == nil { startPolling() }
            }
            throw error
        }
        guard code == activeCode else { return }
        baseName = data.name
        baseItems = data.items
        basePhotos = data.photos ?? []
        revision = data.revision
        isLoaded = true
        isOffline = false
        applyOverlay()
        saveCache()
        renameMembership(code, to: data.name)
        if pollingTask == nil { startPolling() }
    }

    private func startPolling() {
        pollingTask?.cancel()
        guard let code = activeCode else { return }
        pollingTask = Task { [weak self] in
            var backoff = 3
            while !Task.isCancelled {
                guard let self else { return }
                do {
                    let client = APIClient(baseURL: try self.normalizedServerURL(), listCode: code)
                    let result = try await client.waitForChange(since: self.revision)
                    if Task.isCancelled || code != self.activeCode { return }
                    if result.revision > self.revision || !self.pendingOps.isEmpty {
                        try await self.refresh()
                    }
                    backoff = 3
                } catch {
                    if Task.isCancelled { return }
                    if SyncFailure.of(error) == .listGone {
                        self.errorMessage = AppError.friendly("list_not_found")
                        if let server = self.cacheServer { OfflineStore.delete(server: server, code: code) }
                        return
                    }
                    try? await Task.sleep(for: .seconds(backoff))
                    backoff = min(backoff * 2, 30)
                    if Task.isCancelled || code != self.activeCode { return }
                    try? await self.refresh()
                }
            }
        }
    }

    // MARK: - Item actions

    func addItems(_ text: String) async {
        UserDefaults.standard.set(authorName, forKey: "authorName")
        enqueue { PendingLogic.enqueueAdd($0, text: text, author: trimmedAuthor, newId: allocTempId) }
        await syncAfterChange()
    }

    func toggle(_ item: ShoppingItem) async {
        if item.id == inFlightAddId {
            enqueue { $0 + [.setDone(id: item.id, done: !item.done)] }
        } else {
            enqueue { PendingLogic.enqueueSetDone($0, id: item.id, done: !item.done) }
        }
        await syncAfterChange()
    }

    func edit(_ item: ShoppingItem, text: String) async {
        if item.id == inFlightAddId {
            let value = text.trimmed
            if !value.isEmpty { enqueue { $0 + [.edit(id: item.id, text: value)] } }
        } else {
            enqueue { PendingLogic.enqueueEdit($0, id: item.id, text: text) }
        }
        await syncAfterChange()
    }

    func delete(_ item: ShoppingItem) async {
        if item.id == inFlightAddId {
            enqueue { $0 + [.delete(id: item.id)] }
        } else {
            enqueue { PendingLogic.enqueueDelete($0, id: item.id) }
        }
        await syncAfterChange()
    }

    /// Drop of an open item onto another one: it takes that place in the shared
    /// order. Items not yet on the server cannot be placed there.
    func applyOrder(moved id: Int, order: [Int]) async {
        guard !PendingLogic.isTemp(id), let index = order.firstIndex(of: id) else { return }
        let after: Int? = index == 0 ? nil : order[index - 1]
        if let after, PendingLogic.isTemp(after) { return }
        enqueue { PendingLogic.enqueueMove($0, id: id, after: after) }
        await syncAfterChange()
    }

    func clearDone() async {
        enqueue { PendingLogic.enqueueClearDone($0) }
        await syncAfterChange()
    }

    func rename(_ name: String) async {
        let value = name.trimmed
        guard !value.isEmpty, let code = activeCode else { return }
        enqueue { PendingLogic.enqueueRename($0, name: value) }
        renameMembership(code, to: value)
        await syncAfterChange()
    }

    private func renameMembership(_ code: String, to name: String) {
        guard let index = memberships.firstIndex(where: { $0.code == code }), memberships[index].name != name else { return }
        memberships[index].name = name
        persist()
    }

    /// "Liste verlassen und löschen": deletes the list on the server, then
    /// leaves it here. After the last list the start screen appears again.
    func deleteActiveList() async {
        guard let code = activeCode else { return }
        // Only this copy exists: leaving deletes it.
        if isLocal { return leave(code) }
        var deleted = false
        await perform {
            do {
                try await self.current().deleteList()
            } catch {
                // Already gone on the server: nothing left to delete.
                if SyncFailure.of(error) != .listGone {
                    if case AppError.server(let detail) = error, detail == "HTTP 405" {
                        throw AppError.message(loc("Dein Server unterstützt das Löschen noch nicht. Bitte aktualisiere den Server."))
                    }
                    throw error
                }
            }
            deleted = true
        }
        if deleted { leave(code) }
    }

    // MARK: - Photos

    /// The photo is kept on this device first, then queued like any change.
    func addPhoto(_ image: UIImage, caption: String, remember: Bool) async -> Bool {
        guard let prepared = PhotoProcessor.prepare(image) else {
            errorMessage = loc("Das Foto konnte nicht verarbeitet werden.")
            return false
        }
        guard let code = activeCode, let server = cacheServer else { return false }
        let text = caption.trimmed
        let name = "local-\(UUID().uuidString)"
        OfflineStore.savePhoto(prepared.full, server: server, code: code, name: name, thumb: false)
        OfflineStore.savePhoto(prepared.thumb, server: server, code: code, name: name, thumb: true)
        let photo = ItemPhoto(id: allocTempId(), name: name, thumb: true)
        enqueue {
            $0 + [.addPhoto(clientId: allocTempId(), photo: photo, text: text, author: trimmedAuthor,
                            remember: remember && !text.isEmpty, done: false, removed: false)]
        }
        await syncAfterChange()
        return true
    }

    func addFromLibrary(_ photo: RememberedPhoto) async -> Bool {
        let ref = ItemPhoto(id: photo.id, name: photo.name, thumb: photo.thumb)
        enqueue { $0 + [.addWithPhoto(clientId: allocTempId(), photo: ref, author: trimmedAuthor, done: false)] }
        await syncAfterChange()
        return true
    }

    func forget(_ photo: RememberedPhoto) async {
        enqueue { $0 + [.forget(photoId: photo.id)] }
        await syncAfterChange()
    }

    /// From memory, from this device, else from the server - a downloaded
    /// photo is kept on the device, so it shows offline too. Offline the
    /// viewer gets the thumbnail when the full image was never loaded.
    func loadImage(name: String, thumb: Bool) async -> UIImage? {
        guard let code = activeCode, let server = cacheServer else { return nil }
        let key = "\(code)/\(name)/\(thumb ? "t" : "f")" as NSString
        if let cached = imageCache.object(forKey: key) { return cached }
        var data = OfflineStore.photo(server: server, code: code, name: name, thumb: thumb)
        if data == nil, !isLocal, let base = try? normalizedServerURL(),
           let downloaded = try? await APIClient(baseURL: base, listCode: code).imageData(name: name, thumb: thumb) {
            OfflineStore.savePhoto(downloaded, server: server, code: code, name: name, thumb: thumb)
            data = downloaded
        }
        if data == nil, !thumb { data = OfflineStore.photo(server: server, code: code, name: name, thumb: true) }
        guard let data, let image = UIImage(data: data) else { return nil }
        imageCache.setObject(image, forKey: key)
        return image
    }

    // MARK: - Lists without server

    /// A list only on this device: no server needed, it opens at once.
    func createLocalList(name: String) {
        let title = name.trimmed
        guard !title.isEmpty else { return }
        // An address typed on the welcome screen but not used is not kept.
        serverAddress = UserDefaults.standard.string(forKey: "serverAddress") ?? ""
        let code = LocalLists.newCode()
        let empty = OfflineSnapshot(name: title, items: [], photos: [], revision: 0)
        OfflineStore.save(OfflineState(snapshot: empty, ops: []), server: LocalLists.server, code: code)
        addMemberships([Membership(code: code, name: title, local: true)], activate: code)
        loadCache()
    }

    /// Settings without server: checks the address and uses it from now on
    /// (then offers to move the local lists there).
    func useServer(_ address: String) async {
        await perform {
            let url = try Self.normalize(address)
            let api = await self.resolveServer(url)
            _ = try await APIClient(baseURL: api).info()
            self.adopt(server: api)
            await self.loadMetadata()
        }
    }

    /// List menu: offers to move the open local list to the server.
    func offerUpload() {
        if let active = activeMembership, active.isLocal, hasServer { uploadOffer = [active] }
    }

    /// Moves `lists` to the server, one by one; stops at the first failure
    /// (lists moved so far stay moved, the rest stays on this device).
    func upload(_ lists: [Membership]) async {
        uploadOffer = nil
        guard let server = try? normalizedServerURL(), !isUploading else { return }
        isUploading = true
        defer { isUploading = false }
        do {
            for list in lists where list.isLocal {
                try await upload(list, to: server)
            }
        } catch {
            errorMessage = friendlyMessage(error)
        }
    }

    /// Creates `list` on `server`, queues its items and photos like changes
    /// made offline and sends them. What cannot be sent now stays queued and
    /// follows when the list is opened.
    private func upload(_ list: Membership, to server: URL) async throws {
        let snapshot = OfflineStore.load(server: LocalLists.server, code: list.code)?.snapshot
            ?? OfflineSnapshot(name: list.name, items: [], photos: [], revision: 0)
        let created = try await APIClient(baseURL: server).createList(name: list.name)
        let code = Links.normalizeCode(created.code) ?? created.code
        let key = server.absoluteString
        var next = -1
        var ops = LocalLists.recreate(snapshot) {
            defer { next -= 1 }
            return next
        }
        let empty = OfflineSnapshot(name: created.name, items: [], photos: [], revision: 0)
        OfflineStore.movePhotos(fromServer: LocalLists.server, fromCode: list.code, toServer: key, toCode: code)
        OfflineStore.delete(server: LocalLists.server, code: list.code)
        OfflineStore.save(OfflineState(snapshot: empty, ops: ops), server: key, code: code)
        if let index = memberships.firstIndex(where: { $0.code == list.code }) {
            memberships[index] = Membership(code: code, name: created.name)
        }
        let wasActive = list.code == activeCode
        if wasActive {
            resetListState()
            activeCode = code
            showMembershipName()
        }
        persist()
        let sync = OfflineSync(client: APIClient(baseURL: server, listCode: code), server: key, code: code)
        defer {
            OfflineStore.save(OfflineState(snapshot: empty, ops: ops), server: key, code: code)
            if wasActive {
                loadCache()
                Task { try? await refresh() }
            }
        }
        while let op = ops.first {
            do {
                ops = try await sync.send(op).update(ops)
            } catch {
                guard SyncFailure.of(error) == .other else { throw error }
                ops.removeAll { $0 == op }
            }
        }
    }

    // MARK: - Sharing

    private var shareBase: URL? { publicShare ?? publicAPI ?? (try? normalizedServerURL()) }
    private var apiBase: URL? { publicAPI ?? (try? normalizedServerURL()) }

    func shareText(for membership: Membership) -> String {
        guard let shareBase, let apiBase else { return membership.name }
        return loc(
            "Komm in meine Einkaufsliste „%@“:\n%@\n\nIn der ShoppingList-App öffnen:\n%@",
            membership.name,
            Links.shareLink(base: shareBase, code: membership.code),
            Links.appLink(api: apiBase, code: membership.code)
        )
    }

    func bundleShareText(_ links: BundleLinks) -> String {
        loc("Komm in meine Einkaufslisten:\n%@\n\nIn der ShoppingList-App öffnen:\n%@", links.web, links.app)
    }

    func createBundle(codes: [String]) async -> BundleLinks? {
        var result: BundleLinks?
        await perform {
            if self.shareBase == nil || self.apiBase == nil { await self.loadMetadata() }
            let token = try await APIClient(baseURL: try self.normalizedServerURL()).createBundle(codes: codes)
            guard let shareBase = self.shareBase, let apiBase = self.apiBase else { throw AppError.invalidURL }
            result = BundleLinks(
                web: Links.bundleShareLink(base: shareBase, token: token),
                app: Links.appBundleLink(api: apiBase, token: token)
            )
        }
        return result
    }

    // MARK: - Helpers

    private func perform(_ action: () async throws -> Void) async {
        guard !isBusy else { return }
        isBusy = true
        errorMessage = nil
        do {
            try await action()
        } catch {
            errorMessage = friendlyMessage(error)
        }
        isBusy = false
    }
}

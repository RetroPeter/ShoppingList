import Foundation

struct APIClient {
    let baseURL: URL
    let listCode: String?

    private static let session: URLSession = {
        let configuration = URLSessionConfiguration.default
        configuration.timeoutIntervalForRequest = 50
        configuration.timeoutIntervalForResource = 120
        return URLSession(configuration: configuration)
    }()

    init(baseURL: URL, listCode: String? = nil) {
        self.baseURL = baseURL
        self.listCode = listCode
    }

    // MARK: - Request plumbing

    private func makeURL(_ path: String, query: [URLQueryItem] = []) throws -> URL {
        guard var components = URLComponents(url: baseURL, resolvingAgainstBaseURL: false) else {
            throw URLError(.badURL)
        }
        var basePath = components.path
        if !basePath.hasSuffix("/") { basePath += "/" }
        components.path = basePath + path
        components.queryItems = query.isEmpty ? nil : query
        if let encoded = components.percentEncodedQuery {
            components.percentEncodedQuery = encoded.replacingOccurrences(of: "+", with: "%2B")
        }
        guard let url = components.url else { throw URLError(.badURL) }
        return url
    }

    private func request(
        path: String,
        method: String = "GET",
        body: Data? = nil,
        query: [URLQueryItem] = [],
        timeout: TimeInterval? = nil,
        headers: [String: String] = [:]
    ) throws -> URLRequest {
        var request = URLRequest(url: try makeURL(path, query: query))
        request.httpMethod = method
        request.httpBody = body
        request.setValue("application/json", forHTTPHeaderField: "Accept")
        if body != nil {
            request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        }
        if let listCode {
            request.setValue(listCode, forHTTPHeaderField: "X-ShoppingList-List")
        }
        for (name, value) in headers {
            request.setValue(value, forHTTPHeaderField: name)
        }
        if let timeout {
            request.timeoutInterval = timeout
        }
        return request
    }

    private func json(_ object: [String: Any]) throws -> Data {
        try JSONSerialization.data(withJSONObject: object)
    }

    private func validated(_ data: Data, _ response: URLResponse) throws -> Data {
        guard let http = response as? HTTPURLResponse else { throw URLError(.badServerResponse) }
        guard (200..<300).contains(http.statusCode) else {
            let detail = (try? JSONDecoder().decode(APIErrorBody.self, from: data).detail)
                ?? "HTTP \(http.statusCode)"
            throw AppError.server(detail)
        }
        return data
    }

    private func perform(_ request: URLRequest) async throws -> Data {
        let (data, response) = try await Self.session.data(for: request)
        return try validated(data, response)
    }

    private func decode<T: Decodable>(_ data: Data, as type: T.Type) throws -> T {
        let decoder = JSONDecoder()
        decoder.keyDecodingStrategy = .convertFromSnakeCase
        return try decoder.decode(type, from: data)
    }

    private func send<T: Decodable>(_ request: URLRequest, as type: T.Type) async throws -> T {
        try decode(try await perform(request), as: type)
    }

    // MARK: - Server

    func info() async throws -> APIInfo {
        try await send(request(path: "info", timeout: 10), as: APIInfo.self)
    }

    func words() async throws -> WordsResponse {
        try await send(request(path: "words"), as: WordsResponse.self)
    }

    func emojiCatalog() async throws -> [EmojiEntry] {
        let data = try await perform(request(path: "emoji/emoji.json"))
        return try JSONDecoder().decode(EmojiCatalog.self, from: data).emojis
    }

    // MARK: - Lists and bundles

    func createList(name: String) async throws -> CreatedList {
        let body = try json(["name": name])
        return try await send(request(path: "lists", method: "POST", body: body), as: CreatedList.self)
    }

    func createBundle(codes: [String]) async throws -> String {
        let body = try json(["codes": codes])
        return try await send(request(path: "bundles", method: "POST", body: body), as: BundleToken.self).token
    }

    func fetchBundle(token: String) async throws -> [Membership] {
        let req = try request(path: "bundle", headers: ["X-ShoppingList-Bundle": token])
        return try await send(req, as: BundleResponse.self).lists
    }

    func fetchList() async throws -> ListData {
        try await send(request(path: "list"), as: ListData.self)
    }

    func renameList(_ name: String) async throws {
        let body = try json(["name": name])
        _ = try await perform(request(path: "list", method: "PATCH", body: body))
    }

    /// Deletes the whole list on the server, for everyone who has its code.
    func deleteList() async throws {
        _ = try await perform(request(path: "list", method: "DELETE"))
    }

    func waitForChange(since revision: Int) async throws -> EventsResponse {
        try await send(
            request(path: "events", query: [URLQueryItem(name: "since", value: String(revision))], timeout: 45),
            as: EventsResponse.self
        )
    }

    // MARK: - Items

    @discardableResult
    func addItems(_ text: String, author: String) async throws -> AddResponse {
        var object: [String: Any] = ["text": text]
        if !author.isEmpty { object["author"] = author }
        return try await send(request(path: "items", method: "POST", body: try json(object)), as: AddResponse.self)
    }

    func addPhotoItem(photoID: Int, author: String) async throws -> AddResponse {
        var object: [String: Any] = ["photo_id": photoID]
        if !author.isEmpty { object["author"] = author }
        return try await send(request(path: "items", method: "POST", body: try json(object)), as: AddResponse.self)
    }

    func setDone(itemID: Int, done: Bool) async throws {
        let body = try json(["done": done])
        _ = try await perform(request(path: "items/\(itemID)", method: "PATCH", body: body))
    }

    func editText(itemID: Int, text: String) async throws {
        let body = try json(["text": text])
        _ = try await perform(request(path: "items/\(itemID)", method: "PATCH", body: body))
    }

    func deleteItem(itemID: Int) async throws {
        _ = try await perform(request(path: "items/\(itemID)", method: "DELETE"))
    }

    /// Shared order: the item goes right after `after` (nil = first).
    func moveItem(itemID: Int, after: Int?) async throws {
        let object: [String: Any] = ["after": after.map { $0 as Any } ?? NSNull()]
        _ = try await perform(request(path: "items/\(itemID)/move", method: "POST", body: try json(object)))
    }

    func clearDoneItems() async throws {
        _ = try await perform(
            request(path: "items", method: "DELETE", query: [URLQueryItem(name: "done", value: "true")])
        )
    }

    // MARK: - Photos

    func uploadPhoto(_ jpeg: Data, text: String, author: String, persist: Bool) async throws -> PhotoCreated {
        var query = [URLQueryItem(name: "persist", value: persist ? "true" : "false")]
        if !text.isEmpty { query.append(URLQueryItem(name: "text", value: text)) }
        if !author.isEmpty { query.append(URLQueryItem(name: "author", value: author)) }
        var req = try request(path: "photos", method: "POST", query: query, timeout: 90)
        req.setValue("image/jpeg", forHTTPHeaderField: "Content-Type")
        let (data, response) = try await Self.session.upload(for: req, from: jpeg)
        return try decode(try validated(data, response), as: PhotoCreated.self)
    }

    func putThumb(photoID: Int, jpeg: Data) async throws {
        var req = try request(path: "photos/\(photoID)/thumb", method: "PUT", timeout: 60)
        req.setValue("image/jpeg", forHTTPHeaderField: "Content-Type")
        let (data, response) = try await Self.session.upload(for: req, from: jpeg)
        _ = try validated(data, response)
    }

    func forgetPhoto(photoID: Int) async throws {
        _ = try await perform(request(path: "photos/\(photoID)", method: "DELETE"))
    }

    func imageData(name: String, thumb: Bool) async throws -> Data {
        let query = [URLQueryItem(name: "size", value: thumb ? "thumb" : "full")]
        return try await perform(request(path: "images/\(name)", query: query))
    }
}

enum AppError: LocalizedError {
    case server(String)
    case invalidURL
    case message(String)
    case offline

    static var offlineMessage: String { loc("Keine Verbindung zum Server. Diese Aktion geht nur online.") }

    var errorDescription: String? {
        switch self {
        case .offline:
            return Self.offlineMessage
        case .invalidURL:
            return loc("Bitte eine gültige Serveradresse eingeben.")
        case .message(let text):
            return text
        case .server(let detail):
            return Self.friendly(detail)
        }
    }

    static func friendly(_ detail: String) -> String {
        switch detail {
        case "list_not_found":
            return loc("Liste nicht gefunden. Bitte den Code prüfen. Listen werden nach langer Inaktivität gelöscht.")
        case "bundle_not_found":
            return loc("Dieser Einladungslink ist abgelaufen oder ungültig.")
        case "rate_limited":
            return loc("Zu viele Anfragen. Bitte kurz warten und noch einmal versuchen.")
        case "bundle_size":
            return loc("Ein Bündel braucht mindestens 2 und höchstens 20 Listen.")
        case "photo_limit":
            return loc("Das Limit für gemerkte Fotos ist erreicht.")
        default:
            return detail
        }
    }
}

/// How a failed request is handled by the offline buffer.
enum SyncFailure {
    /// No connection (or the server is unreachable): keep the changes, retry later.
    case offline
    case cancelled
    /// 404 list_not_found.
    case listGone
    /// The server rejected the request: retrying will not help.
    case other

    static func of(_ error: Error) -> SyncFailure {
        if error is CancellationError { return .cancelled }
        if let urlError = error as? URLError {
            return urlError.code == .cancelled ? .cancelled : .offline
        }
        if case AppError.server(let detail) = error, detail == "list_not_found" { return .listGone }
        // Proxy or server trouble (5xx, timeout, rate limit): keep the changes and retry later.
        if case AppError.server(let detail) = error,
           detail.hasPrefix("HTTP 5") || detail == "HTTP 408" || detail == "HTTP 429" || detail == "rate_limited" { return .offline }
        return .other
    }
}

/// Text for an alert: connection problems get one friendly sentence.
func friendlyMessage(_ error: Error) -> String {
    if SyncFailure.of(error) == .offline { return AppError.offlineMessage }
    return error.localizedDescription
}

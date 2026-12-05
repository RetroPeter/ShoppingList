import Foundation

/// What a pasted code or link points to.
struct JoinTarget {
    enum Kind {
        case list(String)
        case bundle(String)
    }

    let kind: Kind
    /// Server named by the link (nil for a bare code).
    let server: URL?
    /// true: `server` is the API address (shoppinglist:// link);
    /// false: it is the address of a web link and may need resolving via /info.
    let isAPI: Bool
}

/// Code, bundle and link handling, same rules as the web client.
enum Links {
    private static let alphabet = Set("0123456789abcdefghjkmnpqrstvwxyz")

    static func normalizeCode(_ raw: String) -> String? {
        var s = raw.lowercased().filter { !$0.isWhitespace && $0 != "-" }
        s = s.replacingOccurrences(of: "o", with: "0")
        s = s.replacingOccurrences(of: "i", with: "1")
        s = s.replacingOccurrences(of: "l", with: "1")
        guard s.count == 26, s.allSatisfy({ alphabet.contains($0) }) else { return nil }
        return s
    }

    static func normalizeBundle(_ raw: String) -> String? {
        let s = raw.lowercased().filter { !$0.isWhitespace && $0 != "-" }
        guard s.hasPrefix("b") else { return nil }
        return normalizeCode(String(s.dropFirst()))
    }

    static func formatCode(_ code: String) -> String {
        var groups: [String] = []
        var current = ""
        for character in code {
            current.append(character)
            if current.count == 4 {
                groups.append(current)
                current = ""
            }
        }
        if !current.isEmpty { groups.append(current) }
        return groups.joined(separator: "-")
    }

    /// http(s) address without query/fragment and with exactly one trailing slash.
    static func cleanBase(_ url: URL) -> URL? {
        guard var components = URLComponents(url: url, resolvingAgainstBaseURL: false),
              let scheme = components.scheme?.lowercased(),
              scheme == "http" || scheme == "https",
              let host = components.host, !host.isEmpty,
              components.user == nil, components.password == nil else {
            return nil
        }
        // Plain http only for the local network; every other server needs https.
        if scheme == "http" && !isLocalHost(host) { return nil }
        components.scheme = scheme
        components.host = host.lowercased()
        components.query = nil
        components.fragment = nil
        var path = components.path
        while path.hasSuffix("/") { path.removeLast() }
        components.path = path + "/"
        return components.url
    }

    /// Hosts for which plain http is acceptable: loopback, private and
    /// link-local ranges, CGNAT (Tailscale), `.local`/`.lan`/`.home.arpa`/
    /// `.internal` names and single-label names. Literal addresses are
    /// parsed, never resolved.
    static func isLocalHost(_ rawHost: String) -> Bool {
        var host = rawHost.trimmingCharacters(in: CharacterSet(charactersIn: "[]")).lowercased()
        while host.hasSuffix(".") { host.removeLast() }
        if host.isEmpty { return false }
        if host.contains(":") {
            if host == "::1" { return true }
            let first = host.split(separator: ":", omittingEmptySubsequences: false).first.map(String.init) ?? ""
            guard let value = Int(first.isEmpty ? "0" : first, radix: 16) else { return false }
            return (value & 0xfe00) == 0xfc00 || (value & 0xffc0) == 0xfe80
        }
        let parts = host.split(separator: ".", omittingEmptySubsequences: false)
        if parts.count == 4, parts.allSatisfy({ !$0.isEmpty && $0.allSatisfy(\.isASCII) && $0.allSatisfy(\.isNumber) }) {
            let n = parts.compactMap { Int($0) }
            guard n.count == 4, n.allSatisfy({ (0...255).contains($0) }) else { return false }
            return n[0] == 10 || n[0] == 127
                || (n[0] == 172 && (16...31).contains(n[1]))
                || (n[0] == 192 && n[1] == 168)
                || (n[0] == 169 && n[1] == 254)
                || (n[0] == 100 && (64...127).contains(n[1]))
        }
        return parts.count == 1 || [".local", ".lan", ".home.arpa", ".internal"].contains { host.hasSuffix($0) }
    }

    static func shareLink(base: URL, code: String) -> String {
        (cleanBase(base) ?? base).absoluteString + "#" + formatCode(code)
    }

    static func bundleShareLink(base: URL, token: String) -> String {
        (cleanBase(base) ?? base).absoluteString + "#b" + token
    }

    static func appLink(api: URL, code: String) -> String {
        appLink(api: api, fragment: formatCode(code))
    }

    static func appBundleLink(api: URL, token: String) -> String {
        appLink(api: api, fragment: "b" + token)
    }

    private static func appLink(api: URL, fragment: String) -> String {
        var address = (cleanBase(api) ?? api).absoluteString
        if address.hasSuffix("/") { address.removeLast() }
        var allowed = CharacterSet.alphanumerics
        allowed.insert(charactersIn: "-_.!~*'()")
        let encoded = address.addingPercentEncoding(withAllowedCharacters: allowed) ?? address
        return "shoppinglist://join?api=" + encoded + "#" + fragment
    }

    /// Accepts a bare code, a share link, a bundle link or a shoppinglist:// link,
    /// also inside a longer text (a pasted message).
    static func parse(_ input: String) -> JoinTarget? {
        let trimmedInput = input.trimmed
        if let code = normalizeCode(trimmedInput) {
            return JoinTarget(kind: .list(code), server: nil, isAPI: false)
        }
        if let token = normalizeBundle(trimmedInput) {
            return JoinTarget(kind: .bundle(token), server: nil, isAPI: false)
        }
        guard let regex = try? NSRegularExpression(
            pattern: "(?:https?|shoppinglist)://[^\\s<>]+",
            options: [.caseInsensitive]
        ) else { return nil }
        let text = input as NSString
        let matches = regex.matches(in: input, range: NSRange(location: 0, length: text.length))
        let junk = CharacterSet(charactersIn: ".,;:!?)\"'”“»«")
        for match in matches {
            let raw = text.substring(with: match.range).trimmingCharacters(in: junk)
            guard let components = URLComponents(string: raw),
                  let fragment = components.fragment else { continue }
            let kind: JoinTarget.Kind
            if let code = normalizeCode(fragment) {
                kind = .list(code)
            } else if let token = normalizeBundle(fragment) {
                kind = .bundle(token)
            } else {
                continue
            }
            if components.scheme?.lowercased() == "shoppinglist" {
                let api = components.queryItems?.first(where: { $0.name == "api" })?.value
                let server = api.flatMap { URL(string: $0) }.flatMap { cleanBase($0) }
                return JoinTarget(kind: kind, server: server, isAPI: true)
            }
            guard let url = URL(string: raw), let base = cleanBase(url) else { continue }
            return JoinTarget(kind: kind, server: base, isAPI: false)
        }
        return nil
    }
}

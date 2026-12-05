import Foundation

/// Word suggestions while typing (same matching as the web client).
enum Suggestions {
    static func fold(_ s: String) -> String {
        s.lowercased()
            .replacingOccurrences(of: "ß", with: "ss")
            .folding(options: .diacriticInsensitive, locale: nil)
    }

    private static let separators = CharacterSet(charactersIn: ",;\n")

    static func tail(of input: String) -> String {
        if let range = input.rangeOfCharacter(from: separators, options: .backwards) {
            return String(input[range.upperBound...]).trimmed
        }
        return input.trimmed
    }

    static func suggest(_ input: String, words: [Word]) -> [Word] {
        let last = tail(of: input)
        guard last.count >= 2, !words.isEmpty else { return [] }
        let foldedTail = fold(last)
        let tokens = foldedTail.split(whereSeparator: { $0.isWhitespace }).map(String.init)
        guard !tokens.isEmpty else { return [] }
        var matches: [Word] = []
        for word in words {
            let parts = fold(word.word).split(whereSeparator: { $0.isWhitespace })
            let ok = tokens.allSatisfy { token in parts.contains { $0.hasPrefix(token) } }
            if ok { matches.append(word) }
        }
        matches.sort { a, b in
            let aExact = fold(a.word) == foldedTail
            let bExact = fold(b.word) == foldedTail
            return aExact && !bExact
        }
        return Array(matches.prefix(8))
    }

    static func apply(_ word: String, to input: String) -> String {
        if let range = input.rangeOfCharacter(from: separators, options: .backwards) {
            let head = String(input[..<range.upperBound])
            let spacer = head.hasSuffix("\n") ? "" : " "
            return head + spacer + word
        }
        return word
    }

    static func searchEmoji(_ query: String, in catalog: [EmojiEntry]) -> [EmojiEntry] {
        let terms = fold(query).split(whereSeparator: { $0.isWhitespace }).map(String.init)
        guard !terms.isEmpty else { return catalog }
        return catalog.filter { entry in
            let haystack = fold(entry.de + " " + entry.en + " " + entry.k)
            let tokens = haystack.components(separatedBy: CharacterSet.alphanumerics.inverted)
            return terms.allSatisfy { term in tokens.contains { $0.hasPrefix(term) } }
        }
    }
}

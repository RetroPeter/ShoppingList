package com.retropeter.shoppinglist

import java.util.Locale

/**
 * Autocompletion from the server's word list (GET /words). Only the last
 * item of a bulk input counts ("Milch, Tom" completes "Tom"); the emoji is
 * still assigned by the server when the item is added.
 */
object WordSuggestions {
    private const val MAX = 8
    private const val MIN_TYPED = 2
    private val separators = Regex("[^\\p{L}\\p{N}]+")

    /** Index where the last item starts: the server splits on `,`, `;` and newlines. */
    fun lastItemStart(text: String): Int = text.indexOfLast { it == ',' || it == ';' || it == '\n' } + 1

    /**
     * Words where every typed word is the start of one of their words
     * (case and umlauts ignored: "kase" finds Käse). Words starting with
     * the typed text come first, shorter ones before longer ones - a word
     * typed in full stays, first, so a tap still completes its spelling.
     * Nothing below [MIN_TYPED] letters.
     */
    fun suggest(words: List<Word>, text: String): List<Word> {
        val typed = fold(text.substring(lastItemStart(text))).trim()
        if (typed.length < MIN_TYPED) return emptyList()
        val parts = parts(typed)
        if (parts.isEmpty()) return emptyList()
        return words.asSequence()
            .map { it to fold(it.word) }
            .filter { (_, folded) ->
                val own = parts(folded)
                parts.all { part -> own.any { it.startsWith(part) } }
            }
            .sortedWith(compareBy({ (_, folded) -> !folded.startsWith(typed) }, { (_, folded) -> folded.length }))
            .take(MAX)
            .map { it.first }
            .toList()
    }

    /** [text] with its last item replaced by [word]. */
    fun complete(text: String, word: Word): String {
        val prefix = text.substring(0, lastItemStart(text))
        val gap = if (prefix.isNotEmpty() && !prefix.last().isWhitespace()) " " else ""
        return prefix + gap + word.word
    }

    private fun parts(text: String): List<String> = text.split(separators).filter { it.isNotEmpty() }

    /** Lower case with ß -> ss (like the server's casefold) and umlauts without dots. */
    private fun fold(text: String): String =
        text.uppercase(Locale.ROOT).lowercase(Locale.ROOT)
            .replace('ä', 'a').replace('ö', 'o').replace('ü', 'u')
}

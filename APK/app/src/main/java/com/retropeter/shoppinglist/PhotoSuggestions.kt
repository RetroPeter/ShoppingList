package com.retropeter.shoppinglist

import java.util.Locale

/** Library photos offered in the add dialog. */
object PhotoSuggestions {
    private val separators = Regex("[^\\p{L}\\p{N}]+")

    /**
     * Blank [query]: the whole library. Otherwise only photos where every
     * typed word is the prefix of some label word. Newest first. Words are
     * runs of letters/digits: an emoji in front of a label ("🦄 Käse") and
     * punctuation never count.
     */
    fun filter(photos: List<LibraryPhoto>, query: String): List<LibraryPhoto> {
        val typed = words(query)
        val newestFirst = photos.sortedByDescending { it.createdAt }
        if (typed.isEmpty()) return newestFirst
        return newestFirst.filter { photo ->
            val label = words(photo.label)
            typed.all { word -> label.any { it.startsWith(word) } }
        }
    }

    private fun words(text: String): List<String> =
        casefold(text).split(separators).filter { it.isNotEmpty() }

    /** Close to Python's str.casefold for our purposes: ß -> ss, then lower case. */
    private fun casefold(text: String): String =
        text.uppercase(Locale.ROOT).lowercase(Locale.ROOT)
}

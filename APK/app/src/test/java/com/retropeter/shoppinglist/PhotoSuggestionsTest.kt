package com.retropeter.shoppinglist

import org.junit.Assert.assertEquals
import org.junit.Test

class PhotoSuggestionsTest {
    private fun photo(id: Long, label: String, createdAt: Long = id) =
        LibraryPhoto(id = id, name = "$id.jpg", label = label, thumb = true, createdAt = createdAt)

    private val milk = photo(1, "Hafermilch Barista", createdAt = 100)
    private val cheese = photo(2, "Käse (Gouda)", createdAt = 300)
    private val beer = photo(3, "Weißbier", createdAt = 200)
    private val library = listOf(milk, cheese, beer)

    private fun ids(query: String) = PhotoSuggestions.filter(library, query).map { it.id }

    @Test
    fun emptyQueryShowsAllNewestFirst() {
        assertEquals(listOf(2L, 3L, 1L), ids(""))
        assertEquals(listOf(2L, 3L, 1L), ids("   "))
    }

    @Test
    fun wordPrefixMatches() {
        assertEquals(listOf(1L), ids("hafer"))
        assertEquals(listOf(1L), ids("bar"))
        assertEquals(listOf(2L), ids("gou"))
    }

    @Test
    fun infixDoesNotMatch() {
        assertEquals(emptyList<Long>(), ids("milch"))
        assertEquals(emptyList<Long>(), ids("ouda"))
    }

    @Test
    fun everyTypedWordMustMatchSomeLabelWord() {
        assertEquals(listOf(1L), ids("bar haf"))
        assertEquals(emptyList<Long>(), ids("bar käse"))
    }

    @Test
    fun matchingIgnoresCase() {
        assertEquals(listOf(2L), ids("KÄSE"))
        assertEquals(listOf(1L), ids("HaFeR"))
    }

    @Test
    fun matchingFoldsSharpS() {
        assertEquals(listOf(3L), ids("WEISS"))
        assertEquals(listOf(3L), ids("weiß"))
    }

    @Test
    fun matchesKeepNewestFirst() {
        val a = photo(10, "Apfel rot", createdAt = 1)
        val b = photo(11, "Apfelsaft", createdAt = 5)
        assertEquals(listOf(11L, 10L), PhotoSuggestions.filter(listOf(a, b), "apf").map { it.id })
    }

    @Test
    fun leadingEmojiOfLabelIsIgnored() {
        val unicorn = photo(20, "🦄 Käse", createdAt = 1)
        val flag = photo(21, "🇮🇹 Pasta", createdAt = 2)
        val both = listOf(unicorn, flag)
        assertEquals(listOf(20L), PhotoSuggestions.filter(both, "kä").map { it.id })
        assertEquals(listOf(21L), PhotoSuggestions.filter(both, "pas").map { it.id })
        assertEquals(listOf(20L), PhotoSuggestions.filter(both, "🦄 käse").map { it.id })
        assertEquals(listOf(21L, 20L), PhotoSuggestions.filter(both, "").map { it.id })
    }

    @Test
    fun punctuationSeparatesWords() {
        assertEquals(listOf(2L), ids("(gouda"))
        assertEquals(listOf(1L), ids("hafer,"))
    }
}

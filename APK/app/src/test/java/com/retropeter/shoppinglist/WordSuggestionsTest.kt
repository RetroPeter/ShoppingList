package com.retropeter.shoppinglist

import org.junit.Assert.assertEquals
import org.junit.Test

class WordSuggestionsTest {

    private val words = listOf(
        Word("Tomaten", "🍅"),
        Word("Tomatenmark", "🥫"),
        Word("Passierte Tomaten", "🍅"),
        Word("Käse", "🧀"),
        Word("Frischkäse", "🧀"),
        Word("Milch", "🥛"),
        Word("Tomato paste", "🥫"),
        Word("Süßkartoffel", "🍠"),
    )

    private fun suggest(text: String) = WordSuggestions.suggest(words, text).map { it.word }

    @Test
    fun prefixMatchesComeFirstShortestFirst() {
        assertEquals(listOf("Tomaten", "Tomatenmark", "Tomato paste", "Passierte Tomaten"), suggest("toma"))
    }

    @Test
    fun everyTypedWordMustStartAWord() {
        assertEquals(listOf("Passierte Tomaten"), suggest("pass tom"))
        assertEquals(emptyList<String>(), suggest("mate"))
    }

    @Test
    fun caseUmlautsAndSharpSAreIgnored() {
        assertEquals(listOf("Käse"), suggest("KAS"))
        assertEquals(listOf("Süßkartoffel"), suggest("suss"))
    }

    @Test
    fun onlyTheLastBulkItemCounts() {
        assertEquals(listOf("Milch"), suggest("Tomaten, Mi"))
        assertEquals(listOf("Käse"), suggest("Milch;kä"))
    }

    @Test
    fun nothingForTooShortInput() {
        assertEquals(emptyList<String>(), suggest("t"))
        assertEquals(emptyList<String>(), suggest("Tomaten, "))
    }

    @Test
    fun fullyTypedWordStaysFirst() {
        assertEquals(listOf("Milch"), suggest("milch"))
        assertEquals(listOf("Tomaten", "Tomatenmark", "Passierte Tomaten"), suggest("tomaten"))
    }

    @Test
    fun completeReplacesTheLastItem() {
        val milch = Word("Milch", "🥛")
        assertEquals("Milch", WordSuggestions.complete("mi", milch))
        assertEquals("Tomaten, Milch", WordSuggestions.complete("Tomaten, mi", milch))
        assertEquals("Tomaten, Milch", WordSuggestions.complete("Tomaten,mi", milch))
    }
}

package com.retropeter.shoppinglist

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Search against the real bundled data (unit tests run in the module directory). */
class EmojiCatalogTest {

    private val emojis = Json { ignoreUnknownKeys = true }
        .decodeFromString<EmojiData>(File("src/main/assets/emoji/emoji.json").readText())
        .emojis

    private fun first(query: String) = EmojiCatalog.search(emojis, query).first().e

    @Test
    fun findsGermanAndEnglishNames() {
        assertEquals("🍺", first("bier"))
        assertEquals("🍺", first("beer"))
        assertEquals("🍅", first("tomate"))
        assertEquals("🦄", first("einhorn"))
    }

    @Test
    fun ignoresCaseAndUmlauts() {
        assertEquals("🧀", first("KASE"))
        assertEquals("🧀", first("käse"))
    }

    @Test
    fun everyWordMustMatch() {
        assertEquals("❤️", first("rotes herz"))
        assertTrue(EmojiCatalog.search(emojis, "rotes herz").all { it.k.contains("herz") })
    }

    @Test
    fun blankQueryFindsNothing() {
        assertTrue(EmojiCatalog.search(emojis, "  ").isEmpty())
    }

    @Test
    fun dataCoversAllGroupsWithBothLanguages() {
        assertEquals(9, emojis.map { it.g }.toSet().size)
        assertTrue(emojis.all { it.en.isNotEmpty() && it.de.isNotEmpty() })
        assertTrue(emojis.none { Regex("[\\x{1F3FB}-\\x{1F3FF}]").containsMatchIn(it.e) })
    }
}

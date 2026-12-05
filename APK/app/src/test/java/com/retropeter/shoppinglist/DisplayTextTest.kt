package com.retropeter.shoppinglist

import org.junit.Assert.assertEquals
import org.junit.Test

class DisplayTextTest {
    private fun item(text: String, emoji: String?) = Item(id = 1, text = text, emoji = emoji)

    @Test
    fun emojiGoesInFront() {
        assertEquals("🦄 Käse", item("Käse", "🦄").displayText)
        assertEquals("👨‍👩‍👧 Familienpackung", item("Familienpackung", "👨‍👩‍👧").displayText)
    }

    @Test
    fun withoutEmojiTheTextStays() {
        assertEquals("Milch", item("Milch", null).displayText)
        assertEquals("", item("", null).displayText)
    }

    @Test
    fun emojiAloneWhenTheTextIsEmpty() {
        assertEquals("🦄", item("", "🦄").displayText)
        assertEquals("🦄", item("  ", "🦄").displayText)
    }
}

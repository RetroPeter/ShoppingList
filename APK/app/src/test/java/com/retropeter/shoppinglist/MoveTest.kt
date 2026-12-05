package com.retropeter.shoppinglist

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MoveTest {

    private fun item(id: Long, done: Boolean = false) = Item(id = id, text = "i$id", done = done)

    @Test
    fun followsTheOpenItemInFront() {
        val items = listOf(item(1), item(2), item(3))
        assertNull(openItemBefore(items, 1))
        assertEquals(2L, openItemBefore(items, 3))
    }

    @Test
    fun doneItemsInBetweenAreSkipped() {
        // Done items keep their place in the shared order but are shown apart.
        val items = listOf(item(1), item(2, done = true), item(3))
        assertEquals(1L, openItemBefore(items, 3))
        val doneFirst = listOf(item(2, done = true), item(1))
        assertNull(openItemBefore(doneFirst, 1))
    }
}

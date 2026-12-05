package com.retropeter.shoppinglist

import org.junit.Assert.*
import org.junit.Test

class ListSessionTest {
    @Test fun returningToTheSameListDoesNotReviveOldCallbacks() {
        val sessions = ListSession()
        val a = ListIdentity("https://one.example", "a")
        val first = sessions.activate(a)
        sessions.activate(ListIdentity("https://one.example", "b"))
        val current = sessions.activate(a)
        assertFalse(sessions.isCurrent(first))
        assertTrue(sessions.isCurrent(current))
    }
    @Test fun leavingRejectsPendingPhotoAndUndoResults() {
        val sessions = ListSession()
        val source = sessions.activate(ListIdentity("https://one.example", "a"))
        sessions.activate(null)
        assertFalse(sessions.isCurrent(source))
    }
}

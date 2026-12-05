package com.retropeter.shoppinglist

import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class FollowedListsTest {
    private val a = FollowedList(ListIdentity("https://one.example/api", "0123456789abcdefgh01234567"), "Food")
    private val b = FollowedList(ListIdentity("https://one.example/api", "123456789abcdefgh012345678"), "Clothes")

    @Test fun addingAnotherListKeepsTheFirstAndSelectsTheNewOne() {
        val saved = FollowedLists().upsert(a).upsert(b)
        assertEquals(listOf(a, b), saved.lists)
        assertEquals(b.identity, saved.active)
    }
    @Test fun joiningAgainUpdatesTheNameWithoutChangingOrder() {
        val saved = FollowedLists().upsert(a).upsert(b).upsert(a.copy(name = "Groceries"))
        assertEquals(listOf("Groceries", "Clothes"), saved.lists.map { it.name })
        assertEquals(a.identity, saved.active)
    }
    @Test fun sameCodeOnAnotherServerIsAnotherList() {
        val other = a.copy(identity = a.identity.copy(apiUrl = "https://two.example/api"))
        val saved = FollowedLists().upsert(a).upsert(other)
        assertEquals(2, saved.lists.size)
        assertEquals(other.identity, saved.active)
    }
    @Test fun sameNameDoesNotMergeLists() {
        assertEquals(2, FollowedLists().upsert(a).upsert(b.copy(name = "Food")).lists.size)
    }
    @Test fun selectingAnExistingListKeepsOrderAndUnknownSelectionDoesNothing() {
        val saved = FollowedLists().upsert(a).upsert(b).select(a.identity)
        assertEquals(listOf(a, b), saved.lists)
        assertEquals(a.identity, saved.active)
        assertEquals(saved, saved.select(ListIdentity("https://unknown.example", "unknown")))
    }
    @Test fun removingActiveSelectsFirstRemainingButRemovingInactiveKeepsSelection() {
        val saved = FollowedLists().upsert(a).upsert(b)
        assertEquals(a.identity, saved.remove(b.identity).active)
        assertEquals(b.identity, saved.remove(a.identity).active)
        assertNull(saved.remove(a.identity).remove(b.identity).activeList)
    }
    @Test fun renameDoesNotSelectTheRenamedList() {
        val saved = FollowedLists().upsert(a).upsert(b).rename(a.identity, "Fruit")
        assertEquals(b.identity, saved.active)
        assertEquals("Fruit", saved.lists.first().name)
    }
    @Test fun restartPreservesActiveSelection() {
        val saved = FollowedLists().upsert(a).upsert(b).select(a.identity)
        val encoded = Json.encodeToString(saved)
        assertEquals(saved, FollowedLists.decode(encoded, "", null, ""))
    }
    @Test fun legacyListIsRetainedAndNormalized() {
        val saved = FollowedLists.fromLegacy("https://one.example/api/", "0123-4567-89ab-cdef-gh01-2345-67", "Food")
        assertEquals(listOf(a), saved.lists)
        assertEquals(a.identity, saved.active)
        assertTrue(FollowedLists.fromLegacy("https://one.example", null, "").lists.isEmpty())
    }
    @Test fun missingActiveFallsBackToFirstSavedList() {
        val encoded = Json.encodeToString(FollowedLists(listOf(a, b), ListIdentity("https://gone.example", "gone")))
        assertEquals(a.identity, FollowedLists.decode(encoded, "", null, "").active)
    }
    @Test fun damagedJsonRecoversLegacyList() {
        assertEquals(listOf(a), FollowedLists.decode("{broken", a.identity.apiUrl, a.identity.code, a.name).lists)
    }
    @Test fun addAllKeepsActiveAndSkipsDuplicates() {
        val a = FollowedList(ListIdentity("https://s", "a".repeat(26)), "A")
        val b = FollowedList(ListIdentity("https://s", "b".repeat(26)), "B")
        val c = FollowedList(ListIdentity("https://s", "c".repeat(26)), "C")
        val lists = FollowedLists().upsert(a).addAll(listOf(b, a.copy(name = "A2"), c))
        assertEquals(a.identity, lists.active)
        assertEquals(listOf("A2", "B", "C"), lists.lists.map { it.name })
    }
}

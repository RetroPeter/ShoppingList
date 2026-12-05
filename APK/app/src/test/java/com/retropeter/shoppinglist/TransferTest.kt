package com.retropeter.shoppinglist

import androidx.lifecycle.ViewModelStore
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.*
import io.ktor.http.content.TextContent
import kotlinx.serialization.json.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class TransferTest {
    private val a = FollowedList(ListIdentity("https://one.example", "0123456789abcdefgh01234567"), "Food")
    private val b = FollowedList(ListIdentity("https://one.example", "123456789abcdefgh012345678"), "Clothes")
    private val item = Item(7, "Milk", author = "Alex", done = true)

    @Test fun transferAndUndoKeepTheActiveListAndUseBothCodesInHeaders() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val requests = mutableListOf<Pair<String, Headers>>()
        val store = MemorySettings().apply { followedLists = FollowedLists().upsert(b).upsert(a) }
        val vm = ShoppingListViewModel(store) { url, code ->
            ShoppingListClient(url, code, MockEngine.create {
                dispatcher = StandardTestDispatcher(testScheduler)
                addHandler { request ->
                    requests += request.url.encodedPath to request.headers
                    if (request.url.encodedPath.endsWith("/transfer")) {
                        val payload = Json.parseToJsonElement((request.body as TextContent).text).jsonObject
                        assertEquals("Shirt", payload["text"]?.jsonPrimitive?.content)
                        assertEquals(true, payload["expected"]?.jsonObject?.get("done")?.jsonPrimitive?.boolean)
                        assertEquals("Alex", payload["expected"]?.jsonObject?.get("author")?.jsonPrimitive?.content)
                        assertFalse((request.body as TextContent).text.contains(b.identity.code))
                    }
                    val response = when {
                        request.url.encodedPath == "/info" -> "{}"
                        request.url.encodedPath.endsWith("/undo") -> """{"ok":true}"""
                        request.url.encodedPath.endsWith("/transfer") -> """{"operation_id":"operation","item":{"id":7,"text":"Shirt"},"revision":3,"target_revision":2}"""
                        else -> """{"name":"Food","items":[],"photos":[],"revision":1}"""
                    }
                    respond(response, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
                }
            })
        }
        vm.onBackground()
        val owner = ViewModelStore().apply { put("vm", vm) }
        try {
            advanceUntilIdle()
            var saved = false
            vm.transfer(item, b, "Shirt", null) { saved = true }
            advanceUntilIdle()
            assertTrue(saved)
            assertEquals(a.identity, store.followedLists.active)
            val move = requests.first { it.first.endsWith("/transfer") }
            assertEquals(a.identity.code, move.second[LIST_HEADER])
            assertEquals(b.identity.code, move.second[TARGET_LIST_HEADER])
            vm.undoTransfer(7, b.identity, "operation", vm.state.value.session)
            advanceUntilIdle()
            assertTrue(requests.any { it.first.endsWith("/transfer/undo") })
            assertEquals(a.identity, store.followedLists.active)
        } finally { owner.clear(); runCurrent(); Dispatchers.resetMain() }
    }

    @Test fun otherServerAndStaleUndoNeverSendRequests() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val store = MemorySettings().apply { followedLists = FollowedLists().upsert(b).upsert(a) }
        val requests = mutableListOf<String>()
        val vm = ShoppingListViewModel(store) { url, code ->
            ShoppingListClient(url, code, MockEngine.create {
                dispatcher = StandardTestDispatcher(testScheduler)
                addHandler { request ->
                    requests += request.url.encodedPath
                    respond(if (request.url.encodedPath == "/info") "{}" else """{"name":"Food","items":[],"photos":[],"revision":1}""", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType,"application/json"))
                }
            })
        }
        vm.onBackground()
        val owner = ViewModelStore().apply { put("vm", vm) }
        try {
            advanceUntilIdle()
            requests.clear()
            vm.transfer(item, b.copy(identity = b.identity.copy(apiUrl = "https://other.example")), "Shirt", null) {}
            vm.undoTransfer(item.id, b.identity, "operation", -1)
            advanceUntilIdle()
            assertEquals(emptyList<String>(), requests)
        } finally { owner.clear(); runCurrent(); Dispatchers.resetMain() }
    }

    @Test fun duplicateKeepsSourceAndEditorOpen() = runTest {
        rejectTransferWith("transfer_duplicate", TransferFailure.DUPLICATE, HttpStatusCode.Conflict)
    }
    @Test fun missingDestinationDoesNotForgetTheSourceMembership() = runTest {
        rejectTransferWith("transfer_target_not_found", TransferFailure.TARGET_GONE, HttpStatusCode.NotFound)
    }
    @Test fun oldServerExplainsThatAnUpdateIsNeeded() = runTest {
        rejectTransferWith("Not Found", TransferFailure.UNAVAILABLE, HttpStatusCode.NotFound)
    }
    private fun TestScope.rejectTransferWith(detail: String, expected: TransferFailure, status: HttpStatusCode) {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val store = MemorySettings().apply { followedLists = FollowedLists().upsert(b).upsert(a) }
        val vm = ShoppingListViewModel(store) { url, code ->
            ShoppingListClient(url, code, MockEngine.create {
                dispatcher = StandardTestDispatcher(testScheduler)
                addHandler { request ->
                    if (request.url.encodedPath.endsWith("/transfer"))
                        respond("""{"detail":"$detail"}""", status, headersOf(HttpHeaders.ContentType,"application/json"))
                    else respond(if (request.url.encodedPath == "/info") "{}" else """{"name":"Food","items":[],"photos":[],"revision":1}""", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType,"application/json"))
                }
            })
        }
        vm.onBackground()
        val owner = ViewModelStore().apply { put("vm", vm) }
        try {
            advanceUntilIdle()
            var closed = false
            vm.transfer(item, b, "Shirt", null) { closed = true }
            advanceUntilIdle()
            assertFalse(closed)
            assertFalse(vm.state.value.transferBusy)
            assertEquals(AppError.Transfer(expected), vm.state.value.transferError)
            assertEquals(a.identity, store.followedLists.active)
            assertEquals(2, store.followedLists.lists.size)
        } finally { owner.clear(); runCurrent(); Dispatchers.resetMain() }
    }

}

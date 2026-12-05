package com.retropeter.shoppinglist

import androidx.lifecycle.ViewModelStore
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.test.*
import kotlinx.coroutines.withContext
import kotlinx.coroutines.awaitCancellation
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ShoppingListViewModelTest {
    private val a = FollowedList(ListIdentity("https://one.example", "0123456789abcdefgh01234567"), "Food")
    private val b = FollowedList(ListIdentity("https://two.example", "123456789abcdefgh012345678"), "Clothes")
    private val jsonHeaders = headersOf(HttpHeaders.ContentType, "application/json")

    private fun TestScope.withVm(
        saved: FollowedLists = FollowedLists().upsert(b).upsert(a),
        requests: MutableList<String> = mutableListOf(),
        configureStore: MemorySettings.() -> Unit = {},
        paused: Boolean = true,
        offline: OfflineStore = OfflineStore.None,
        handler: suspend (String, String?, String) -> Pair<String, HttpStatusCode> = { path, code, _ ->
            when (path) {
                "/info" -> "{}" to HttpStatusCode.OK
                "/list" -> """{"name":"${if (code == a.identity.code) "Food" else "Clothes"}","items":[],"photos":[],"revision":1}""" to HttpStatusCode.OK
                else -> error("Unexpected request $path")
            }
        },
        body: TestScope.(ShoppingListViewModel, MemorySettings) -> Unit,
    ) {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val store = MemorySettings().apply { followedLists = saved }.apply(configureStore)
        val vm = ShoppingListViewModel(store, offline) { url, code ->
            val engine = MockEngine.create {
                dispatcher = StandardTestDispatcher(testScheduler)
                addHandler { request ->
                    requests += request.url.encodedPath
                    val (response, status) = handler(request.url.encodedPath, request.headers[LIST_HEADER], request.url.host)
                    respond(response, status, jsonHeaders)
                }
            }
            ShoppingListClient(url, code, engine)
        }
        if (paused) vm.onBackground()
        val owner = ViewModelStore().apply { put("vm", vm) }
        try { body(vm, store) } finally { owner.clear(); runCurrent(); Dispatchers.resetMain() }
    }

    @Test fun selectingAnotherListKeepsBothAndLoadsItsServer() = runTest {
        withVm { vm, store ->
            advanceUntilIdle()
            vm.selectList(b.identity)
            advanceUntilIdle()
            assertEquals("https://two.example", vm.state.value.apiUrl)
            assertEquals("Clothes", vm.state.value.name)
            assertEquals(2, store.followedLists.lists.size)
        }
    }

    @Test fun selectingCurrentListDoesNotInvalidateItsSession() = runTest {
        withVm { vm, _ ->
            advanceUntilIdle()
            val session = vm.state.value.session
            vm.selectList(a.identity)
            assertEquals(session, vm.state.value.session)
        }
    }

    @Test fun lateListNotFoundDoesNotForgetNewlySelectedList() = runTest {
        val release = CompletableDeferred<Unit>()
        withVm(handler = { path, code, _ ->
            if (path == "/info") "{}" to HttpStatusCode.OK
            else if (code == a.identity.code) {
                withContext(NonCancellable) { release.await() }
                """{"detail":"list_not_found"}""" to HttpStatusCode.NotFound
            } else """{"name":"Clothes","items":[],"photos":[],"revision":1}""" to HttpStatusCode.OK
        }) { vm, store ->
            runCurrent()
            vm.selectList(b.identity)
            release.complete(Unit)
            advanceUntilIdle()
            assertEquals(b.identity, store.followedLists.active)
            assertEquals(2, store.followedLists.lists.size)
            assertNull(vm.state.value.certPrompt)
            assertNull(vm.state.value.error)
        }
    }

    @Test fun changingDefaultServerDoesNotLeaveTheActiveList() = runTest {
        withVm { vm, store ->
            advanceUntilIdle()
            vm.saveSettings("Alex", "https://default.example")
            assertEquals("https://default.example", store.defaultApiUrl)
            assertEquals(a.identity, store.followedLists.active)
            assertEquals("https://one.example", vm.state.value.apiUrl)
        }
    }

    @Test fun leavingActiveListSelectsRemainingList() = runTest {
        withVm { vm, store ->
            advanceUntilIdle()
            vm.leave()
            advanceUntilIdle()
            assertEquals(listOf(b), store.followedLists.lists)
            assertEquals(b.identity, store.followedLists.active)
            assertEquals("Clothes", vm.state.value.name)
        }
    }

    @Test fun staleUndoDoesNotAddAnItemToAnotherList() = runTest {
        val requests = mutableListOf<String>()
        withVm(requests = requests) { vm, _ ->
            advanceUntilIdle()
            val source = vm.state.value.session
            vm.selectList(b.identity)
            advanceUntilIdle()
            requests.clear()
            vm.restore(Item(1, "Milk"), source)
            advanceUntilIdle()
            assertEquals(emptyList<String>(), requests)
            assertTrue(vm.state.value.items.isEmpty())
        }
    }

    @Test fun creationFailurePreservesActiveListAndMemberships() = runTest {
        withVm(handler = { path, _, _ ->
            when (path) {
                "/info" -> "{}" to HttpStatusCode.OK
                "/lists" -> """{"detail":"busy"}""" to HttpStatusCode.ServiceUnavailable
                else -> """{"name":"Food","items":[],"photos":[],"revision":1}""" to HttpStatusCode.OK
            }
        }) { vm, store ->
            advanceUntilIdle()
            vm.createList("New", "https://other.example")
            advanceUntilIdle()
            assertEquals(a.identity, store.followedLists.active)
            assertEquals(2, store.followedLists.lists.size)
            assertNotNull(vm.state.value.listConnectionError)
        }
    }

    @Test fun creatingListUsesActiveServerAndKeepsPreviousList() = runTest {
        withVm(saved = FollowedLists().upsert(b), handler = { path, _, _ ->
            when (path) {
                "/info" -> "{}" to HttpStatusCode.OK
                "/lists" -> """{"code":"0123456789abcdefgh01234567","name":"Food"}""" to HttpStatusCode.Created
                else -> """{"name":"Food","items":[],"photos":[],"revision":1}""" to HttpStatusCode.OK
            }
        }) { vm, store ->
            advanceUntilIdle()
            vm.createList("Food")
            advanceUntilIdle()
            assertEquals("https://two.example", vm.state.value.apiUrl)
            assertEquals(2, store.followedLists.lists.size)
            assertEquals(a.identity.code, store.followedLists.active?.code)
        }
    }

    @Test fun joiningSavedListDoesNotDuplicateIt() = runTest {
        withVm { vm, store ->
            advanceUntilIdle()
            vm.join(b.identity.code, b.identity.apiUrl)
            advanceUntilIdle()
            assertEquals(2, store.followedLists.lists.size)
            assertEquals(b.identity, store.followedLists.active)
        }
    }

    @Test fun switchingBackToARejectsTheFirstASession() = runTest {
        val release = CompletableDeferred<Unit>()
        var loads = 0
        withVm(handler = { path, code, _ ->
            if (path == "/info") "{}" to HttpStatusCode.OK
            else if (code == a.identity.code && ++loads == 1) {
                withContext(NonCancellable) { release.await() }
                """{"name":"Old A","items":[{"id":9,"text":"Old"}],"photos":[],"revision":90}""" to HttpStatusCode.OK
            } else """{"name":"Current","items":[],"photos":[],"revision":1}""" to HttpStatusCode.OK
        }) { vm, store ->
            runCurrent()
            val first = vm.state.value.session
            vm.selectList(b.identity)
            runCurrent()
            vm.selectList(a.identity)
            release.complete(Unit)
            advanceUntilIdle()
            assertEquals(a.identity, store.followedLists.active)
            assertNotEquals(first, vm.state.value.session)
            assertEquals("Current", vm.state.value.name)
            assertTrue(vm.state.value.items.isEmpty())
            assertEquals(1L, vm.state.value.revision)
        }
    }

    @Test fun lateServerCertificateFailureDoesNotOpenPromptOnAnotherServer() = runTest {
        val release = CompletableDeferred<Unit>()
        withVm(handler = { path, _, host ->
            if (path == "/info" && host == "one.example") {
                withContext(NonCancellable) { release.await() }
                throw UntrustedCertificateException(
                    ServerCert("one.example:443", "AA:BB", "one", "one", 0L, 1000L, null),
                    java.io.IOException("untrusted"),
                )
            } else if (path == "/info") "{}" to HttpStatusCode.OK
            else """{"name":"Current","items":[],"photos":[],"revision":1}""" to HttpStatusCode.OK
        }) { vm, _ ->
            runCurrent()
            vm.selectList(b.identity)
            release.complete(Unit)
            advanceUntilIdle()
            assertNull(vm.state.value.certPrompt)
            assertEquals("https://two.example", vm.state.value.apiUrl)
        }
    }

    @Test fun cancelCreationRejectsALateSuccess() = runTest {
        val release = CompletableDeferred<Unit>()
        withVm(handler = { path, _, _ ->
            when (path) {
                "/info" -> "{}" to HttpStatusCode.OK
                "/lists" -> {
                    withContext(NonCancellable) { release.await() }
                    """{"code":"0123456789abcdefgh01234567","name":"Late"}""" to HttpStatusCode.Created
                }
                else -> """{"name":"Food","items":[],"photos":[],"revision":1}""" to HttpStatusCode.OK
            }
        }) { vm, store ->
            advanceUntilIdle()
            vm.createList("Late", "https://new.example")
            runCurrent()
            assertTrue(vm.state.value.listConnectionBusy)
            vm.cancelListConnection()
            release.complete(Unit)
            advanceUntilIdle()
            assertEquals(a.identity, store.followedLists.active)
            assertEquals(2, store.followedLists.lists.size)
            assertFalse(vm.state.value.listConnectionBusy)
        }
    }

    @Test fun creatingOnAnExplicitServerUsesThatServer() = runTest {
        withVm(handler = { path, _, host ->
            when (path) {
                "/info" -> "{}" to HttpStatusCode.OK
                "/lists" -> {
                    assertEquals("other.example", host)
                    """{"code":"0123456789abcdefgh01234567","name":"Other"}""" to HttpStatusCode.Created
                }
                else -> """{"name":"Other","items":[],"photos":[],"revision":1}""" to HttpStatusCode.OK
            }
        }) { vm, store ->
            advanceUntilIdle()
            vm.createList("Other", "https://other.example")
            advanceUntilIdle()
            assertEquals("https://other.example", store.followedLists.active?.apiUrl)
            assertEquals(3, store.followedLists.lists.size)
        }
    }

    @Test fun activeListNotFoundRemovesOnlyThatMembership() = runTest {
        withVm(handler = { path, code, _ ->
            if (path == "/info") "{}" to HttpStatusCode.OK
            else if (code == a.identity.code) """{"detail":"list_not_found"}""" to HttpStatusCode.NotFound
            else """{"name":"Clothes","items":[],"photos":[],"revision":1}""" to HttpStatusCode.OK
        }) { vm, store ->
            advanceUntilIdle()
            assertEquals(listOf(b), store.followedLists.lists)
            assertEquals(b.identity, store.followedLists.active)
            assertEquals(Screen.LIST, vm.state.value.screen)
        }
    }

    @Test fun photoFromAnEarlierSessionCannotUploadToTheNewList() = runTest {
        val requests = mutableListOf<String>()
        withVm(requests = requests) { vm, _ ->
            advanceUntilIdle()
            val source = vm.state.value.session
            vm.selectList(b.identity)
            advanceUntilIdle()
            requests.clear()
            vm.addPhoto(PreparedPhoto(byteArrayOf(1), byteArrayOf(2)), "Milk", false, source)
            advanceUntilIdle()
            assertEquals(emptyList<String>(), requests)
            assertTrue(vm.state.value.items.isEmpty())
        }
    }


    @Test fun leavingForAnotherServerUsesItsCachedWords() = runTest {
        withVm(configureStore = {
            cacheWords(a.identity.apiUrl, WordList("food", listOf(Word("Tomato", "🍅"))))
            cacheWords(b.identity.apiUrl, WordList("clothes", listOf(Word("Shirt", "👕"))))
        }, handler = { path, _, host ->
            if (path == "/info") {
                """{"words_hash":"${if (host == "one.example") "food" else "clothes"}"}""" to HttpStatusCode.OK
            } else """{"name":"Current","items":[],"photos":[],"revision":1}""" to HttpStatusCode.OK
        }) { vm, _ ->
            advanceUntilIdle()
            assertEquals(listOf(Word("Tomato", "🍅")), vm.state.value.words)
            vm.leave()
            advanceUntilIdle()
            assertEquals(listOf(Word("Shirt", "👕")), vm.state.value.words)
        }
    }

    @Test fun leavingForAnOfflineInfoServerDoesNotReuseOldShareBase() = runTest {
        withVm(handler = { path, _, host ->
            when {
                path == "/info" && host == "one.example" -> """{"share_url":"https://share-one.example"}""" to HttpStatusCode.OK
                path == "/info" -> """{"detail":"offline"}""" to HttpStatusCode.ServiceUnavailable
                else -> """{"name":"Current","items":[],"photos":[],"revision":1}""" to HttpStatusCode.OK
            }
        }) { vm, _ ->
            advanceUntilIdle()
            assertTrue(vm.state.value.shareLink!!.startsWith("https://share-one.example/"))
            vm.leave()
            advanceUntilIdle()
            assertNull(vm.state.value.info)
            assertTrue(vm.state.value.shareLink!!.startsWith("https://two.example/"))
        }
    }


    @Test fun missingActiveListFallsBackToRemainingServersMetadata() = runTest {
        val release = CompletableDeferred<Unit>()
        withVm(configureStore = {
            cacheWords(a.identity.apiUrl, WordList("food", listOf(Word("Tomato", "🍅"))))
            cacheWords(b.identity.apiUrl, WordList("clothes", listOf(Word("Shirt", "👕"))))
        }, handler = { path, code, host ->
            when {
                path == "/info" && host == "one.example" -> """{"share_url":"https://share-one.example","words_hash":"food"}""" to HttpStatusCode.OK
                path == "/info" -> "{}" to HttpStatusCode.ServiceUnavailable
                code == a.identity.code -> {
                    release.await()
                    """{"detail":"list_not_found"}""" to HttpStatusCode.NotFound
                }
                else -> """{"name":"Clothes","items":[],"photos":[],"revision":1}""" to HttpStatusCode.OK
            }
        }) { vm, store ->
            runCurrent()
            release.complete(Unit)
            advanceUntilIdle()
            assertEquals(b.identity, store.followedLists.active)
            assertNull(vm.state.value.info)
            assertEquals(listOf(Word("Shirt", "👕")), vm.state.value.words)
            assertTrue(vm.state.value.shareLink!!.startsWith("https://two.example/"))
        }
    }


    @Test fun switchingStopsPollingThePreviousList() = runTest {
        val waiting = mutableSetOf<String?>()
        val stopped = mutableSetOf<String?>()
        withVm(paused = false, handler = { path, code, _ ->
            when (path) {
                "/info" -> "{}" to HttpStatusCode.OK
                "/events" -> {
                    waiting += code
                    try { awaitCancellation() } finally { waiting -= code; stopped += code }
                }
                else -> """{"name":"Current","items":[],"photos":[],"revision":1}""" to HttpStatusCode.OK
            }
        }) { vm, _ ->
            runCurrent()
            assertEquals(setOf(a.identity.code), waiting)
            vm.selectList(b.identity)
            runCurrent()
            assertEquals(setOf(b.identity.code), waiting)
            assertTrue(a.identity.code in stopped)
        }
    }

    @Test fun renamingUpdatesOnlyTheActiveMembership() = runTest {
        var renamed = false
        withVm(handler = { path, _, _ ->
            if (path == "/info") "{}" to HttpStatusCode.OK
            else """{"name":"${if (renamed) "Fruit" else "Food"}","items":[],"photos":[],"revision":1}""" to HttpStatusCode.OK
        }) { vm, store ->
            advanceUntilIdle()
            renamed = true
            vm.rename("Fruit")
            advanceUntilIdle()
            assertEquals(a.identity, store.followedLists.active)
            assertEquals("Fruit", store.followedLists.activeList?.name)
            assertEquals("Clothes", store.followedLists.lists.first { it.identity == b.identity }.name)
            assertEquals("Fruit", vm.state.value.followedLists.first { it.identity == a.identity }.name)
        }
    }

    @Test fun stalePrivacyTextCannotReplaceTheNewServersNotice() = runTest {
        val release = CompletableDeferred<Unit>()
        withVm(handler = { path, _, host ->
            when (path) {
                "/info" -> """{"privacy":{"hash":"same"}}""" to HttpStatusCode.OK
                "/privacy" -> {
                    if (host == "one.example") withContext(NonCancellable) { release.await() }
                    host to HttpStatusCode.OK
                }
                else -> """{"name":"Current","items":[],"photos":[],"revision":1}""" to HttpStatusCode.OK
            }
        }) { vm, _ ->
            runCurrent()
            vm.selectList(b.identity)
            release.complete(Unit)
            advanceUntilIdle()
            assertEquals("two.example", vm.state.value.privacy?.markdown)
        }
    }


    private val a2 = FollowedList(ListIdentity("https://one.example", "2123456789abcdefgh01234567"), "Drinks")

    @Test fun shareOffersOnlyListsOfTheActiveServerActiveFirst() = runTest {
        withVm(saved = FollowedLists().upsert(a2).upsert(b).upsert(a)) { vm, _ ->
            advanceUntilIdle()
            vm.openShare()
            val share = vm.state.value.share!!
            assertEquals(listOf(a, a2), share.candidates)
            assertEquals(listOf(a.identity.code, a2.identity.code), share.selected)
        }
    }

    @Test fun singleSelectionUsesPlainLinkWithoutRequest() = runTest {
        val requests = mutableListOf<String>()
        withVm(saved = FollowedLists().upsert(a2).upsert(a), requests = requests) { vm, _ ->
            advanceUntilIdle()
            vm.openShare()
            vm.toggleShare(a2.identity.code)
            advanceUntilIdle()
            assertEquals(ShareLinks.buildLink("https://one.example", a.identity.code), vm.state.value.share!!.link)
            assertFalse("/bundles" in requests)
        }
    }

    @Test fun multipleSelectionCreatesOneBundle() = runTest {
        val requests = mutableListOf<String>()
        withVm(saved = FollowedLists().upsert(a2).upsert(a), requests = requests, handler = { path, code, _ ->
            when (path) {
                "/info" -> "{}" to HttpStatusCode.OK
                "/list" -> """{"name":"Food","items":[],"photos":[],"revision":1}""" to HttpStatusCode.OK
                "/bundles" -> """{"token":"3123456789abcdefghjkmnpqrs"}""" to HttpStatusCode.Created
                else -> error("Unexpected $path")
            }
        }) { vm, _ ->
            advanceUntilIdle()
            vm.openShare()
            advanceUntilIdle()
            assertEquals("https://one.example/#b3123456789abcdefghjkmnpqrs", vm.state.value.share!!.link)
            vm.toggleShare(a2.identity.code); vm.toggleShare(a2.identity.code)
            advanceUntilIdle()
            assertEquals(1, requests.count { it == "/bundles" })
        }
    }

    @Test fun oldServerReportsBundlesUnsupported() = runTest {
        withVm(saved = FollowedLists().upsert(a2).upsert(a), handler = { path, _, _ ->
            when (path) {
                "/info" -> "{}" to HttpStatusCode.OK
                "/list" -> """{"name":"Food","items":[],"photos":[],"revision":1}""" to HttpStatusCode.OK
                else -> """{"detail":"Not Found"}""" to HttpStatusCode.NotFound
            }
        }) { vm, _ ->
            advanceUntilIdle()
            vm.openShare()
            advanceUntilIdle()
            assertEquals(AppError.BundlesUnsupported, vm.state.value.share!!.error)
        }
    }

    @Test fun bundleJoinHidesKnownListsAndActivatesFirstChosen() = runTest {
        val c = "4123456789abcdefghjkmnpqrs"
        withVm(handler = { path, code, _ ->
            when (path) {
                "/info" -> "{}" to HttpStatusCode.OK
                "/list" -> """{"name":"x","items":[],"photos":[],"revision":1}""" to HttpStatusCode.OK
                "/bundle" -> """{"lists":[{"code":"${a.identity.code}","name":"Food"},{"code":"$c","name":"Garden"},{"code":"${a2.identity.code}","name":"Drinks"}]}""" to HttpStatusCode.OK
                else -> error("Unexpected $path")
            }
        }) { vm, store ->
            advanceUntilIdle()
            assertTrue(vm.openBundle("shoppinglist://join?api=https%3A%2F%2Fone.example#b5123456789abcdefghjkmnpqrs"))
            advanceUntilIdle()
            val pending = vm.state.value.pendingBundle!!
            assertEquals(listOf("Garden", "Drinks"), pending.lists!!.map { it.name })
            vm.confirmBundle(listOf(a2.identity.code, c))
            advanceUntilIdle()
            assertNull(vm.state.value.pendingBundle)
            assertEquals(ListIdentity("https://one.example", c), store.followedLists.active)
            assertEquals(
                listOf(b.identity.code, a.identity.code, c, a2.identity.code),
                store.followedLists.lists.map { it.identity.code },
            )
        }
    }

    @Test fun onlyTheLatestDeepLinkAsksToJoin() = runTest {
        withVm(handler = { path, _, _ ->
            when (path) {
                "/info" -> "{}" to HttpStatusCode.OK
                "/list" -> """{"name":"Drinks","items":[],"photos":[],"revision":1}""" to HttpStatusCode.OK
                "/bundle" -> """{"lists":[{"code":"${a2.identity.code}","name":"Drinks"}]}""" to HttpStatusCode.OK
                else -> error("Unexpected $path")
            }
        }) { vm, _ ->
            advanceUntilIdle()
            val listLink = "shoppinglist://join?api=https%3A%2F%2Fone.example#${a2.identity.code}"
            val bundleLink = "shoppinglist://join?api=https%3A%2F%2Fone.example#b5123456789abcdefghjkmnpqrs"
            vm.openLink(listLink)
            advanceUntilIdle()
            assertEquals("Drinks", vm.state.value.pendingJoin!!.name)
            vm.openLink(bundleLink)
            advanceUntilIdle()
            assertNull(vm.state.value.pendingJoin)
            assertEquals(listOf(a2), vm.state.value.pendingBundle!!.lists)
            vm.openLink(listLink)
            advanceUntilIdle()
            assertNull(vm.state.value.pendingBundle)
            assertEquals("Drinks", vm.state.value.pendingJoin!!.name)
        }
    }

    @Test fun expiredBundleShowsError() = runTest {
        withVm(handler = { path, _, _ ->
            when (path) {
                "/info" -> "{}" to HttpStatusCode.OK
                "/list" -> """{"name":"x","items":[],"photos":[],"revision":1}""" to HttpStatusCode.OK
                else -> """{"detail":"bundle_not_found"}""" to HttpStatusCode.NotFound
            }
        }) { vm, _ ->
            advanceUntilIdle()
            vm.openBundle("https://one.example/#b5123456789abcdefghjkmnpqrs")
            advanceUntilIdle()
            assertEquals(AppError.BundleNotFound, vm.state.value.pendingBundle!!.error)
        }
    }

    @Test fun joinAndOpenLinkRouteBundleLinksToTheBundleDialog() = runTest {
        val requests = mutableListOf<String>()
        withVm(requests = requests, handler = { path, _, _ ->
            when (path) {
                "/info" -> "{}" to HttpStatusCode.OK
                "/list" -> """{"name":"x","items":[],"photos":[],"revision":1}""" to HttpStatusCode.OK
                "/bundle" -> """{"lists":[{"code":"${a2.identity.code}","name":"Drinks"}]}""" to HttpStatusCode.OK
                else -> error("Unexpected $path")
            }
        }) { vm, _ ->
            advanceUntilIdle()
            vm.join("Join: https://one.example/#b5123456789abcdefghjkmnpqrs")
            advanceUntilIdle()
            assertEquals(listOf(a2), vm.state.value.pendingBundle!!.lists)
            assertNull(vm.state.value.listConnectionError)
            vm.cancelBundle()
            vm.openLink("shoppinglist://join?api=https%3A%2F%2Fone.example#b5123456789abcdefghjkmnpqrs")
            advanceUntilIdle()
            assertEquals(listOf(a2), vm.state.value.pendingBundle!!.lists)
            assertNull(vm.state.value.pendingJoin)
            assertEquals(2, requests.count { it == "/bundle" })
        }
    }

    @Test fun lateBundleResultDoesNotReachAnotherSession() = runTest {
        val release = CompletableDeferred<Unit>()
        withVm(saved = FollowedLists().upsert(a2).upsert(b).upsert(a), handler = { path, code, _ ->
            when (path) {
                "/info" -> "{}" to HttpStatusCode.OK
                "/list" -> """{"name":"x","items":[],"photos":[],"revision":1}""" to HttpStatusCode.OK
                "/bundle" -> {
                    withContext(NonCancellable) { release.await() }
                    """{"lists":[{"code":"4123456789abcdefghjkmnpqrs","name":"Garden"}]}""" to HttpStatusCode.OK
                }
                "/bundles" -> {
                    withContext(NonCancellable) { release.await() }
                    """{"token":"3123456789abcdefghjkmnpqrs"}""" to HttpStatusCode.Created
                }
                else -> error("Unexpected $path")
            }
        }) { vm, store ->
            advanceUntilIdle()
            vm.openShare()
            vm.openBundle("shoppinglist://join?api=https%3A%2F%2Fone.example#b5123456789abcdefghjkmnpqrs")
            runCurrent()
            vm.selectList(b.identity)
            release.complete(Unit)
            advanceUntilIdle()
            assertNull(vm.state.value.share)
            assertNull(vm.state.value.pendingBundle)
            assertEquals(3, store.followedLists.lists.size)
            vm.openShare()
            assertEquals(listOf(b.identity), vm.state.value.share!!.candidates.map { it.identity })
            assertEquals(ShareLinks.buildLink("https://two.example", b.identity.code), vm.state.value.share!!.link)
        }
    }

    // --- lists only on this phone ------------------------------------------

    @Test fun withoutServerAListLivesOnThePhoneAndNothingIsRequested() = runTest {
        val requests = mutableListOf<String>()
        val offline = MemoryOffline()
        withVm(saved = FollowedLists(), requests = requests, offline = offline, configureStore = { defaultApiUrl = "" }) { vm, store ->
            assertEquals(Screen.SETTINGS, vm.state.value.screen)
            vm.saveSettings("Alex", LOCAL_SERVER)
            assertEquals(Screen.START, vm.state.value.screen)
            vm.createList("Home", LOCAL_SERVER)
            vm.add("Milk, Eggs")
            vm.toggleDone(vm.state.value.items.first())
            vm.rename("Groceries")
            advanceUntilIdle()
            val state = vm.state.value
            assertEquals(Screen.LIST, state.screen)
            assertTrue(state.isLocal)
            assertEquals(listOf("Milk", "Eggs"), state.items.map { it.text })
            assertTrue(state.items.first().done)
            assertEquals("Groceries", state.name)
            assertEquals("Groceries", store.followedLists.activeList?.name)
            assertEquals(0, state.pendingChanges)
            assertEquals(emptyList<String>(), requests)
            assertEquals(2, offline.saved[store.followedLists.active!!]?.snapshot?.items?.size)
        }
    }

    @Test fun choosingAServerOffersToMoveLocalListsAndMovesThemOnConfirm() = runTest {
        val requests = mutableListOf<String>()
        val offline = MemoryOffline()
        val local = FollowedList(ListIdentity(LOCAL_SERVER, "home"), "Home")
        offline.save(local.identity, OfflineList(OfflineSnapshot("Home", listOf(Item(1, "Milk")))))
        withVm(
            saved = FollowedLists().upsert(local),
            requests = requests,
            offline = offline,
            configureStore = { defaultApiUrl = LOCAL_SERVER },
            handler = { path, _, _ ->
                when (path) {
                    "/lists" -> """{"code":"${a.identity.code}","name":"Home"}""" to HttpStatusCode.OK
                    "/items" -> """{"created":[],"skipped":0,"revision":2}""" to HttpStatusCode.OK
                    "/info" -> "{}" to HttpStatusCode.OK
                    "/list" -> """{"name":"Home","items":[{"id":7,"text":"Milk"}],"photos":[],"revision":2}""" to HttpStatusCode.OK
                    else -> error("Unexpected request $path")
                }
            },
        ) { vm, store ->
            advanceUntilIdle()
            assertEquals(emptyList<String>(), requests)
            vm.saveSettings("Alex", "https://one.example")
            assertEquals(listOf(local), vm.state.value.uploadOffer?.lists)
            vm.confirmUpload()
            advanceUntilIdle()
            val moved = ListIdentity("https://one.example", a.identity.code)
            assertNull(vm.state.value.uploadOffer)
            assertEquals(listOf(moved), store.followedLists.lists.map { it.identity })
            assertEquals(moved, store.followedLists.active)
            assertEquals(listOf("/lists", "/items"), requests.take(2))
            assertNull(offline.saved[local.identity])
            assertEquals(listOf("Milk"), vm.state.value.items.map { it.text })
            assertFalse(vm.state.value.isLocal)
        }
    }

    @Test fun declinedMoveKeepsTheListLocal() = runTest {
        val local = FollowedList(ListIdentity(LOCAL_SERVER, "home"), "Home")
        withVm(saved = FollowedLists().upsert(local), offline = MemoryOffline(), configureStore = { defaultApiUrl = LOCAL_SERVER }) { vm, store ->
            vm.saveSettings("Alex", "https://one.example")
            vm.cancelUpload()
            advanceUntilIdle()
            assertNull(vm.state.value.uploadOffer)
            assertEquals(listOf(local), store.followedLists.lists)
            assertTrue(vm.state.value.isLocal)
        }
    }
}

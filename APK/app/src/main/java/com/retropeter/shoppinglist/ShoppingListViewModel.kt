package com.retropeter.shoppinglist

import androidx.compose.ui.graphics.ImageBitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext


class ShoppingListViewModel(
    private val store: AppSettings,
    private val offlineStore: OfflineStore = OfflineStore.None,
    private val clientFactory: (String, String?) -> ShoppingListClient = { url, code -> ShoppingListClient(url, code) },
) : ViewModel() {
    private val sessions = ListSession()
    private val initialSession = sessions.activate(store.followedLists.active)
    private var activeScope = newActiveScope()
    private fun newActiveScope() = CoroutineScope(viewModelScope.coroutineContext + SupervisorJob(viewModelScope.coroutineContext[Job]))
    fun isCurrentSession(session: Long): Boolean = sessions.isCurrent(session)

    private suspend fun <T> withClient(url: String, code: String?, block: suspend (ShoppingListClient) -> T): T {
        val temporary = clientFactory(url, code)
        return try { block(temporary) } finally { temporary.close() }
    }


    private val _state = MutableStateFlow(
        UiState(
            screen = screenFor(store.userName, store.apiUrl, store.listCode),
            followedLists = store.followedLists.lists,
            session = initialSession,
            defaultApiUrl = store.defaultApiUrl,
            apiUrl = store.apiUrl,
            userName = store.userName,
            swipeGestures = store.swipeGestures,
            code = store.listCode,
            name = store.listName,
            words = store.cachedWords(store.apiUrl)?.words.orEmpty(),
        ),
    )
    val state: StateFlow<UiState> = _state

    private val _messages = Channel<UiEvent>(Channel.BUFFERED)
    val messages: Flow<UiEvent> = _messages.receiveAsFlow()

    private var client: ShoppingListClient? = null
    private var pollJob: Job? = null
    private var infoJob: Job? = null

    private var settingsJob: Job? = null
    private var connectionJob: Job? = null
    private var connectionGeneration = 0L

    // Long polling only while the app is visible: in the background Android
    // cuts the network anyway, and a poll failing there would greet the user
    // with a stale error banner.
    private var paused = false

    // Certificate prompt: what to run again once the certificate is trusted,
    // and fingerprints declined in this session (background requests do not
    // ask again for them; a user action always does).
    private var certRetry: (() -> Unit)? = null
    private val declinedCerts = mutableSetOf<String>()
    private val refreshMutex = Mutex()

    private val host = object : FlowHost {
        override val state get() = _state
        override val listScope get() = activeScope
        override fun isCurrentSession(session: Long) = this@ShoppingListViewModel.isCurrentSession(session)
        override suspend fun <T> withClient(url: String, code: String?, block: suspend (ShoppingListClient) -> T): T =
            this@ShoppingListViewModel.withClient(url, code, block)
        override fun mapError(error: Throwable, user: Boolean, retry: (() -> Unit)?) = error.mapError(user, retry)
    }
    private val privacy = PrivacyFlow(host, store)
    private val share = ShareFlow(host)
    private val servers = ServerResolver(host, store)
    private val joins = JoinFlow(host, store, servers, open = ::activateList, message = { _messages.trySend(UiEvent(it)) })
    private val offline = OfflineQueue(offlineStore)
    private val photos = PhotoLoader(offlineStore, list = ::currentIdentity, client = { client }, isCurrent = ::isCurrentSession)
    private val upload = LocalUpload(host, offlineStore)

    init {
        CertTrust.pins = store::pinnedCert
        // Already in a list: connect on app start. Without a name or server
        // the settings screen comes first (both are required); the privacy
        // notice waits for it.
        if (store.userName.isNotBlank() && store.apiUrl.isNotBlank()) loadInfo()
        if (store.listCode != null) connect()
    }

    private fun screenFor(userName: String, apiUrl: String, code: String?): Screen = when {
        userName.isBlank() || apiUrl.isBlank() -> Screen.SETTINGS
        code == null -> Screen.START
        else -> Screen.LIST
    }

    // --- certificates -----------------------------------------------------

    /**
     * [toAppError] that opens the certificate prompt for an untrusted
     * certificate: always for a [user] action, else unless declined in this
     * session. [retry] runs once the user trusts it.
     */
    private fun Throwable.mapError(user: Boolean = false, retry: (() -> Unit)? = null): AppError {
        val error = toAppError()
        if (error is AppError.UntrustedCertificate) {
            val cert = error.cert
            if (_state.value.certPrompt == null && (user || cert.fingerprint !in declinedCerts)) {
                certRetry = retry
                _state.update { it.copy(certPrompt = cert) }
            }
        }
        return error
    }

    /** "Trust this certificate": pins it for its endpoint and repeats what failed. */
    fun trustCertificate() {
        val cert = _state.value.certPrompt ?: return
        store.pinCert(cert.endpoint, cert.fingerprint)
        declinedCerts.remove(cert.fingerprint)
        val retry = certRetry
        certRetry = null
        _state.update { it.copy(certPrompt = null, settingsError = null, startError = null) }
        retry?.invoke()
    }

    fun declineCertificate() {
        val cert = _state.value.certPrompt ?: return
        declinedCerts += cert.fingerprint
        certRetry = null
        _state.update { it.copy(certPrompt = null) }
    }

    // --- settings ---------------------------------------------------------

    fun setSwipeGestures(enabled: Boolean) {
        store.swipeGestures = enabled
        _state.update { it.copy(swipeGestures = enabled) }
    }

    /**
     * Saves name + server, then runs [onSaved]. A server typed without
     * scheme is probed via GET /info: `https://` first, `http://` when that
     * fails; the current URL is kept without a probe. Saved lists keep their
     * own URL; this preference supplies the default without an active list.
     * [LOCAL_SERVER] = no server: new lists stay on this phone.
     */
    fun saveSettings(userName: String, url: String, onSaved: () -> Unit = {}) {
        val name = userName.trim()
        if (name.isBlank() || _state.value.settingsBusy) return
        if (url == LOCAL_SERVER) {
            applySettings(name, LOCAL_SERVER)
            onSaved()
            return
        }
        val candidates = ShareLinks.serverCandidates(url) ?: return
        servers.known(candidates)?.let {
            applySettings(name, it)
            onSaved()
            return
        }
        _state.update { it.copy(settingsBusy = true, settingsError = null) }
        settingsJob = viewModelScope.launch {
            tryOrElse({
                val server = servers.probe(candidates)
                _state.update { it.copy(settingsBusy = false) }
                applySettings(name, server)
                onSaved()
            }) { e ->
                val error = e.mapError(user = true) { saveSettings(userName, url, onSaved) }
                _state.update { it.copy(settingsBusy = false, settingsError = error) }
            }
        }
    }

    /** Settings closed: a running probe is dropped. */
    fun cancelSettings() {
        settingsJob?.cancel()
        _state.update { it.copy(settingsBusy = false, settingsError = null) }
    }

    private fun applySettings(name: String, apiUrl: String) {
        val previous = store.apiUrl
        val hadServer = store.defaultApiUrl != LOCAL_SERVER
        store.userName = name
        store.defaultApiUrl = apiUrl
        val activeUrl = store.apiUrl
        val changed = activeUrl != previous
        _state.update {
            it.copy(
                userName = name,
                apiUrl = activeUrl,
                defaultApiUrl = apiUrl,
                screen = screenFor(name, activeUrl, store.listCode),
                info = if (changed) null else it.info,
                privacy = if (changed) null else it.privacy,
                words = if (changed) store.cachedWords(activeUrl)?.words.orEmpty() else it.words,
                startError = null,
                settingsError = null,
            )
        }
        loadInfo()
        // A server for the first time: the lists kept on this phone may move there (asks first).
        if (!hadServer && apiUrl != LOCAL_SERVER) offerUpload(store.followedLists.lists.filter { it.identity.isLocal })
    }

    // --- moving local lists to the server ----------------------------------

    /** List menu: offers to move the open local list to the configured server. */
    fun offerUpload() {
        store.followedLists.activeList?.takeIf { it.identity.isLocal }?.let { offerUpload(listOf(it)) }
    }

    private fun offerUpload(lists: List<FollowedList>) {
        if (lists.isNotEmpty()) _state.update { it.copy(uploadOffer = UploadOffer(lists)) }
    }

    fun cancelUpload() {
        if (_state.value.uploadOffer?.busy != true) _state.update { it.copy(uploadOffer = null) }
    }

    /**
     * Moves the offered lists to the configured server (see [LocalUpload]).
     * The open list follows its move; the dialog blocks changes meanwhile.
     */
    fun confirmUpload() {
        val offer = _state.value.uploadOffer ?: return
        val server = store.defaultApiUrl
        if (offer.busy || server == LOCAL_SERVER || server.isBlank()) return
        val active = store.followedLists.active
        val activeMoves = offer.lists.any { it.identity == active }
        // The queue must not write the open list while it moves.
        if (activeMoves) offline.reset()
        _state.update { it.copy(uploadOffer = offer.copy(busy = true, error = null)) }
        viewModelScope.launch {
            val error = tryOrElse<AppError?>({
                upload.upload(offer.lists, server) { old, new ->
                    store.followedLists = store.followedLists.replace(old.identity, new)
                    _state.update { it.copy(followedLists = store.followedLists.lists) }
                }
                null
            }) { e -> e.mapError(user = true) { confirmUpload() } }
            val left = offer.lists.filter { list -> store.followedLists.lists.any { it.identity == list.identity } }
            _state.update { it.copy(uploadOffer = error?.let { e -> UploadOffer(left, error = e) }) }
            val now = store.followedLists.activeList
            when {
                !activeMoves -> Unit
                now != null && now.identity != active -> activateList(now)
                else -> connect()
            }
        }
    }

    // --- server info + privacy notice -------------------------------------

    private fun loadInfo() {
        val url = store.apiUrl
        if (url == LOCAL_SERVER) return
        val session = _state.value.session
        infoJob?.cancel()
        infoJob = activeScope.launch {
            val info = tryOrElse({
                withClient(url, null) { it.info() }
            }) { e ->
                // Not fatal: the share link falls back to the API URL, the
                // next successful refresh tries again.
                if (isCurrentSession(session) && url == store.apiUrl) e.mapError { loadInfo() }
                return@launch
            }
            if (!isCurrentSession(session) || url != store.apiUrl) return@launch
            _state.update { it.copy(info = info) }
            info.wordsHash?.takeIf { it != store.cachedWords(url)?.hash }?.let { loadWords(url) }
            val hash = info.privacy?.hash ?: return@launch
            if (store.userName.isNotBlank() && store.acceptedPrivacyHash(url) != hash &&
                _state.value.privacy == null
            ) {
                privacy.open(required = true, hash = hash)
            }
        }
    }

    /** Not fatal: without the list the add dialog just suggests nothing new. */
    private fun loadWords(url: String) {
        val session = _state.value.session
        activeScope.launch {
            val words = tryOrElse({
                withClient(url, null) { it.words() }
            }) { _ ->
                return@launch
            }
            if (!isCurrentSession(session) || url != store.apiUrl) return@launch
            store.cacheWords(url, words)
            _state.update { it.copy(words = words.words) }
        }
    }

    /** Menu entry: shows the notice of the configured server. */
    fun showPrivacy() = privacy.show()

    /** "Understood": information, not consent - only remembers that it was shown. */
    fun dismissPrivacy() = privacy.dismiss()

    fun retryPrivacy() = privacy.retry()

    // --- create / join / leave --------------------------------------------

    fun cancelListConnection() {
        connectionGeneration += 1
        connectionJob?.cancel()
        connectionJob = null
        certRetry = null
        _state.update { it.copy(listConnectionBusy = false, listConnectionError = null,
            startBusy = false, startError = null, certPrompt = null) }
    }

    private fun listConnection(retry: () -> Unit, block: suspend () -> Triple<String, String, String>) {
        if (_state.value.listConnectionBusy) return
        val generation = ++connectionGeneration
        val session = _state.value.session
        _state.update { it.copy(listConnectionBusy = true, listConnectionError = null, startBusy = true, startError = null) }
        connectionJob = viewModelScope.launch {
            tryOrElse({
                val (url, code, name) = block()
                if (generation != connectionGeneration || !isCurrentSession(session)) return@launch
                openList(url, code, name)
            }) { e ->
                if (generation != connectionGeneration || !isCurrentSession(session)) return@launch
                val error = e.mapError(user = true, retry = retry)
                _state.update { it.copy(listConnectionBusy = false, listConnectionError = error, startBusy = false, startError = error) }
            }
        }
    }

    /** [url] = [LOCAL_SERVER]: a list only on this phone, open at once. */
    fun createList(name: String, url: String = _state.value.apiUrl) {
        val trimmed = name.trim()
        if (trimmed.isEmpty() || trimmed.length > MAX_LIST_NAME) return
        if (url == LOCAL_SERVER) {
            val identity = LocalLists.newIdentity()
            offlineStore.save(identity, OfflineList(OfflineSnapshot(trimmed, emptyList())))
            openList(identity.apiUrl, identity.code, trimmed)
            return
        }
        if (ShareLinks.serverCandidates(url) == null) return
        listConnection(retry = { createList(name, url) }) {
            val resolved = servers.resolve(url)
            val result = withClient(resolved, null) { it.createList(trimmed) }
            Triple(resolved, ShareLinks.normalizeCode(result.code) ?: result.code, result.name)
        }
    }

    fun join(input: String, url: String = _state.value.apiUrl) {
        if (joins.openBundle(input, url)) return
        val target = ShareLinks.parse(input)
        if (target == null) {
            _state.update { it.copy(startError = AppError.InvalidCode, listConnectionError = AppError.InvalidCode) }
            return
        }
        listConnection(retry = { join(input, url) }) {
            val explicit = if (target is JoinTarget.Direct && target.apiUrl == null)
                target.copy(apiUrl = servers.resolve(url)) else target
            val (resolved, list) = servers.resolve(explicit)
            Triple(resolved, target.code, list.name)
        }
    }

    /** Deep link `shoppinglist://join`: always asks first. */
    fun openLink(link: String) = joins.openLink(link)

    fun confirmJoin() = joins.confirmJoin()

    fun cancelJoin() = joins.cancelJoin()

    // --- share dialog -----------------------------------------------------

    fun openShare() = share.open()

    fun toggleShare(code: String) = share.toggle(code)

    fun closeShare() = share.close()

    // --- bundle join ------------------------------------------------------

    /** A bundle link: asks which lists to join. False = no bundle link. */
    fun openBundle(input: String, url: String = store.apiUrl): Boolean = joins.openBundle(input, url)

    fun confirmBundle(codes: List<String>) = joins.confirmBundle(codes)

    fun cancelBundle() = joins.cancelBundle()

    fun selectList(identity: ListIdentity) {
        val lists = store.followedLists
        if (lists.active == identity) return
        val selected = lists.lists.firstOrNull { it.identity == identity } ?: return
        activateList(selected)
    }

    private fun activateList(list: FollowedList) {
        openList(list.identity.apiUrl, list.identity.code, list.name)
    }

    /** Adds or selects a membership, retaining all other lists. */
    private fun openList(url: String, code: String, name: String) {
        val urlChanged = url != _state.value.apiUrl
        teardown()
        store.setList(url, code, name)
        _state.update {
            it.copy(
                screen = screenFor(store.userName, url, code),
                followedLists = store.followedLists.lists,
                defaultApiUrl = store.defaultApiUrl,
                listConnectionBusy = false,
                listConnectionError = null,
                connecting = false,
                refreshing = false,
                apiUrl = url,
                code = code,
                name = name,
                items = emptyList(),
                photos = emptyList(),
                revision = 0L,
                pendingChanges = 0,
                error = null,
                startBusy = false,
                startError = null,
                listGone = false,
                pendingJoin = null,
                info = if (urlChanged) null else it.info,
                privacy = null,
                words = if (urlChanged) store.cachedWords(url)?.words.orEmpty() else it.words,
            )
        }
        loadInfo()
        connect()
    }

    /** Menu "Leave list": client-side only, the server removes idle lists itself. */
    fun leave() {
        currentIdentity()?.let { offlineStore.delete(it) }
        teardown()
        store.clearList()
        val next = store.followedLists.activeList
        if (next != null) activateList(next) else {
            _state.update { backToStart(it, listGone = false) }
            loadInfo()
        }
    }

    private fun backToStart(s: UiState, listGone: Boolean) = s.copy(
        screen = screenFor(store.userName, store.apiUrl, null),
        apiUrl = store.apiUrl,
        followedLists = store.followedLists.lists,
        code = null, name = "", items = emptyList(), photos = emptyList(), revision = 0L, pendingChanges = 0,
        connecting = false, refreshing = false, error = null,
        startBusy = false, startError = null, listGone = listGone,
        info = null, privacy = null, words = store.cachedWords(store.apiUrl)?.words.orEmpty(),
    )

    private fun listGone(from: ShoppingListClient) {
        if (from !== client) return
        leave()
        if (store.listCode == null) _state.update { it.copy(listGone = true) }
        else _messages.trySend(UiEvent(UiMessage.ListGone))
    }

    private fun teardown() {
        activeScope.cancel()
        activeScope = newActiveScope()
        pollJob?.cancel()
        pollJob = null
        infoJob?.cancel()
        infoJob = null
        joins.reset()
        share.reset()
        settingsJob?.cancel()
        cancelListConnection()
        certRetry = null
        dragging = false
        client?.close()
        client = null
        offline.reset()
        photos.clear()
        val session = sessions.activate(store.followedLists.active)
        _state.update { it.copy(session = session, pendingJoin = null, share = null, pendingBundle = null, certPrompt = null,
            transferBusy = false, transferError = null,
            settingsBusy = false, settingsError = null) }
    }

    // --- list sync --------------------------------------------------------

    fun connect() {
        val url = store.apiUrl
        val code = store.listCode ?: return
        loadOffline()
        // A local list has nobody to connect to: the saved copy is the list.
        if (url == LOCAL_SERVER) return
        _state.update { it.copy(connecting = true, error = null) }
        // Tear down the previous connection: otherwise every connect()
        // leaves another poll job and HttpClient running (leak + double load).
        pollJob?.cancel()
        pollJob = null
        this.client?.close()
        val client = clientFactory(url, code)
        this.client = client
        activeScope.launch {
            tryOrElse({
                flush(client)
                val list = client.list()
                if (client !== this@ShoppingListViewModel.client) return@launch
                store.listName = list.name
                applyServer(list)
                _state.update { it.copy(connecting = false) }
                startPolling(client, list.revision)
            }) { e ->
                if (client !== this@ShoppingListViewModel.client) return@launch
                val error = e.mapError(user = true) { connect() }
                if (error == AppError.ListNotFound) {
                    listGone(client)
                } else if (client === this@ShoppingListViewModel.client) {
                    // The saved copy stays visible and usable. Polling retries
                    // quietly and sends the pending changes once the server answers.
                    _state.update { it.copy(connecting = false, error = error) }
                    startPolling(client, _state.value.revision)
                }
            }
        }
    }

    // --- offline copy -------------------------------------------------------

    private fun currentIdentity(): ListIdentity? = store.listCode?.let { ListIdentity(store.apiUrl, it) }

    /** Shows the saved copy of the open list at once (once per list). */
    private fun loadOffline() {
        val identity = currentIdentity() ?: return
        if (!offline.load(identity)) return
        val snap = offline.snapshot ?: return
        _state.update { it.copy(revision = snap.revision) }
        publish()
    }

    /** The list as the user sees it: the saved copy plus the changes not sent yet. */
    private fun publish() {
        val view = offline.view(_state.value.name)
        _state.update {
            it.copy(
                items = if (dragging) it.items else view.items,
                photos = view.photos,
                name = view.name,
                pendingChanges = offline.ops.size,
            )
        }
    }

    private fun applyServer(list: ListResponse) {
        offline.received(list)
        _state.update { it.copy(revision = list.revision, followedLists = store.followedLists.lists, error = null) }
        publish()
    }

    /**
     * A change made here: kept on the phone at once, sent as soon as the
     * server answers (a local list has no server: the change is just kept).
     */
    private fun queue(change: (List<PendingOp>) -> List<PendingOp>) {
        if (currentIdentity() == null) return
        loadOffline()
        offline.change(change)
        publish()
        // While the connection is down, polling sends it as soon as the server is back.
        if (_state.value.error == null) {
            activeScope.launch { refresh() }
        }
    }

    /** Sends the pending changes (see [OfflineQueue.flush]). */
    private suspend fun flush(client: ShoppingListClient) {
        val session = _state.value.session
        offline.flush(
            client,
            isCurrent = { client === this.client },
            onSent = { pending -> _state.update { it.copy(pendingChanges = pending) } },
            report = { report ->
                if (report.skipped > 0) _messages.trySend(UiEvent(UiMessage.Skipped(report.skipped), session))
                if (report.dropped > 0) _messages.trySend(UiEvent(UiMessage.SyncDropped(report.dropped), session))
                if (report.photoLimit) _messages.trySend(UiEvent(UiMessage.PhotoLimit, session))
            },
        )
    }

    private fun startPolling(client: ShoppingListClient, initialRevision: Long) {
        pollJob?.cancel()
        pollJob = null
        if (paused) return
        pollJob = activeScope.launch {
            var revision = initialRevision
            // A single dropped poll (network handover, proxy restart) is
            // retried quietly; the banner only shows a lasting problem.
            var failures = 0
            while (isActive) {
                tryOrElse({
                    val next = client.events(revision)
                    if (client !== this@ShoppingListViewModel.client) return@launch
                    failures = 0
                    if (next > revision) {
                        // Without advancing the revision the next call asks
                        // with the old one again - the server answers
                        // immediately and the loop spins hot.
                        if (refresh()) {
                            revision = maxOf(next, _state.value.revision)
                        } else {
                            delay(5_000)
                        }
                    } else if (_state.value.error != null) {
                        // Poll works again, but nothing changed meanwhile:
                        // refresh anyway so the banner goes away.
                        refresh()
                    }
                }) { e ->
                    if (client !== this@ShoppingListViewModel.client) return@launch
                    val error = e.mapError { connect() }
                    if (error == AppError.ListNotFound) {
                        listGone(client)
                        return@launch
                    }
                    if (++failures == 1 && error !is AppError.UntrustedCertificate) {
                        delay(1_000)
                        continue
                    }
                    _state.update { it.copy(error = error) }
                    delay(5_000)
                }
            }
        }
    }

    /** App no longer visible: stop polling. */
    fun onBackground() {
        paused = true
        pollJob?.cancel()
        pollJob = null
    }

    /** App visible again: load the current state first, then poll again. */
    fun onForeground() {
        if (!paused) return
        paused = false
        if (store.listCode == null) return
        val client = client ?: return connect()
        activeScope.launch {
            refresh()
            if (client === this@ShoppingListViewModel.client) startPolling(client, _state.value.revision)
        }
    }

    /** @return true when the state was updated, false on error. */
    private suspend fun refresh(): Boolean {
        val client = client ?: return false
        return refreshMutex.withLock {
            tryOrElse({
                flush(client)
                val list = client.list()
                if (client !== this.client) return@withLock false
                store.listName = list.name
                applyServer(list)
                // Info failed at start (offline): try again now that the
                // server answers.
                if (_state.value.info == null && infoJob?.isActive != true) loadInfo()
                true
            }) { e ->
                if (client !== this.client) return@withLock false
                val error = e.mapError { connect() }
                if (error == AppError.ListNotFound) {
                    listGone(client)
                } else if (client === this.client) {
                    _state.update { it.copy(error = error) }
                }
                false
            }
        }
    }

    /**
     * Runs a list action; errors become a snackbar, except "list gone"
     * which leads back to the start screen.
     */
    private fun action(
        action: Action,
        refreshAfter: Boolean,
        block: suspend (ShoppingListClient) -> Unit,
    ) {
        val client = client ?: return
        activeScope.launch {
            tryOrElse({
                block(client)
            }) { e ->
                if (client !== this@ShoppingListViewModel.client) return@launch
                val error = e.mapError(user = true) { connect() }
                if (error == AppError.ListNotFound) {
                    listGone(client)
                    return@launch
                }
                if (client === this@ShoppingListViewModel.client) {
                    emit(UiMessage.Failed(action, error), client)
                }
            }
            if (refreshAfter && client === this@ShoppingListViewModel.client) refresh()
        }
    }

    private suspend fun emit(message: UiMessage, from: ShoppingListClient) {
        if (from === client) _messages.send(UiEvent(message, _state.value.session))
    }

    fun add(text: String) {
        val parts = PendingOps.split(text)
        if (parts.isEmpty()) return
        queue { current -> current + parts.map { PendingOp.Add(offline.newClientId(), it, store.userName) } }
    }

    /** Suggestion tapped: one new item with the remembered photo, text = its label. */
    fun addFromLibrary(photo: LibraryPhoto) {
        val ref = PhotoRef(photo.id, photo.name, photo.thumb)
        queue { it + PendingOp.AddWithPhoto(offline.newClientId(), ref, text = null, author = store.userName) }
    }

    /**
     * [remember]: null = leave the library as is, true/false = remember the
     * photo (label = the item text) or remove it from the library. Only
     * photo items can be remembered, and only with a text.
     */
    fun edit(item: Item, newText: String, remember: Boolean? = null) {
        val trimmed = newText.trim()
        val text = trimmed.takeIf { it != item.text }
        val persist = remember?.takeIf { item.photo != null && it != isRemembered(item) }
        if (text == null && persist == null) return
        // Photos may drop their caption, text items and remembered photos need text.
        if (trimmed.isEmpty() && (item.photo == null || (remember ?: isRemembered(item)))) return
        queue { PendingOps.edit(it, item.id, text, persist) }
    }

    fun clearTransferError() { _state.update { it.copy(transferError = null) } }

    fun transfer(item: Item, target: FollowedList, text: String, persist: Boolean?, onSuccess: () -> Unit) {
        if (_state.value.transferBusy) return
        if (target.identity.apiUrl != _state.value.apiUrl) {
            _state.update { it.copy(transferError = AppError.Transfer(TransferFailure.OTHER_SERVER)) }
            return
        }
        if (target.identity.code == _state.value.code || store.followedLists.lists.none { it.identity == target.identity }) return
        if (PendingOps.isTemp(item.id)) {
            _state.update { it.copy(transferError = AppError.Unreachable(null)) }
            return
        }
        val from = client ?: return
        val operation = UUID.randomUUID().toString()
        _state.update { it.copy(transferBusy = true, transferError = null) }
        activeScope.launch {
            try {
                val result = from.transfer(item, target.identity.code, text.trim(), persist, operation)
                if (from !== client) return@launch
                emit(UiMessage.Transferred(item.id, target, result.operationId), from)
                onSuccess()
                refresh()
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) {
                if (from !== client) return@launch
                val error = e.mapError(user = true) { transfer(item, target, text, persist, onSuccess) }
                _state.update { it.copy(transferError = error) }
                if (error == AppError.ListNotFound) listGone(from)
            } finally {
                if (from === client) _state.update { it.copy(transferBusy = false) }
            }
        }
    }

    fun undoTransfer(itemId: Long, target: ListIdentity, operation: String, session: Long) {
        if (!isCurrentSession(session) || target.apiUrl != _state.value.apiUrl) return
        action(Action.RESTORE, refreshAfter = true) { from -> from.undoTransfer(itemId, target.code, operation) }
    }

    fun isRemembered(item: Item): Boolean {
        val photo = item.photo ?: return false
        return _state.value.photos.any { it.id == photo.id }
    }

    fun delete(item: Item) {
        if (currentIdentity() == null) return
        queue { PendingOps.delete(it, item.id) }
        _messages.trySend(UiEvent(UiMessage.Removed(item), _state.value.session))
    }

    /**
     * Undo for a removal: the item comes back as a new entry, in display
     * form so a typed emoji survives. A photo item reuses its photo - the
     * server keeps unused photos for a grace period, this phone until the
     * list is opened again.
     */
    fun restore(item: Item, session: Long = _state.value.session) {
        if (!isCurrentSession(session)) return
        val photo = item.photo
        if (photo == null) {
            add(item.displayText)
            return
        }
        val text = item.displayText.ifEmpty { null }
        queue { ops ->
            val id = offline.newClientId()
            // A photo never sent has no server id yet: it is sent again.
            ops + if (PendingOps.isTemp(photo.id)) {
                PendingOp.AddPhoto(id, photo, text.orEmpty(), store.userName, remember = false)
            } else {
                PendingOp.AddWithPhoto(id, photo, text, store.userName)
            }
        }
    }

    /** Tap on an item: check off / back on. */
    // While an item is dragged the list order is local; a refresh must not
    // put it back mid-drag (the drop sends the move and refreshes).
    private var dragging = false

    fun startDrag() {
        dragging = true
    }

    /** During a drag: [itemId] takes the place of [targetId] (local only). */
    fun dragMove(itemId: Long, targetId: Long) {
        _state.update { s ->
            val from = s.items.indexOfFirst { it.id == itemId }
            val to = s.items.indexOfFirst { it.id == targetId }
            if (from < 0 || to < 0 || from == to) return@update s
            s.copy(items = s.items.toMutableList().apply { add(to, removeAt(from)) })
        }
    }

    /** Drop: the shared order follows the open item now in front of it (none = first). */
    fun finishDrag(itemId: Long) {
        dragging = false
        if (_state.value.items.none { it.id == itemId && !it.done }) return
        val after = openItemBefore(_state.value.items, itemId)
        if (PendingOps.isTemp(itemId) || (after != null && PendingOps.isTemp(after))) {
            // Not on the server yet: the new order cannot be sent, show the saved one.
            publish()
            return
        }
        queue { PendingOps.move(it, itemId, after) }
    }

    fun toggleDone(item: Item) {
        val done = !item.done
        queue { PendingOps.setDone(it, item.id, done) }
    }

    fun clearDone() {
        if (currentIdentity() == null) return
        val count = _state.value.items.count { it.done }
        queue { PendingOps.clearDone(it) }
        if (count > 0) _messages.trySend(UiEvent(UiMessage.Cleared(count), _state.value.session))
    }

    /**
     * Menu action "Leave and delete list": deletes the list on the server for
     * everyone, then leaves it here (the start screen follows after the last list).
     * A local list has only this copy: leaving deletes it.
     */
    fun deleteList() {
        if (currentIdentity()?.isLocal == true) return leave()
        val client = client ?: return
        activeScope.launch {
            tryOrElse({
                try {
                    client.deleteList()
                } catch (e: ListNotFoundException) {
                    // Already gone on the server: nothing left to delete.
                }
                if (client === this@ShoppingListViewModel.client) leave()
            }) { e ->
                if (client !== this@ShoppingListViewModel.client) return@launch
                emit(UiMessage.Failed(Action.DELETE_LIST, e.mapError(user = true) { deleteList() }), client)
            }
        }
    }

    /** Menu action: any member may rename the list (1-60 characters). */
    fun rename(name: String) {
        val newName = name.trim()
        if (newName.isEmpty() || newName.length > MAX_LIST_NAME || newName == _state.value.name) return
        queue { PendingOps.rename(it, newName) }
        store.listName = newName
        _state.update { it.copy(followedLists = store.followedLists.lists) }
    }

    /**
     * [photo] comes from [PhotoProcessor.prepare]. [remember] needs a
     * caption (it becomes the label). The photo is kept on this phone first,
     * then queued like any change.
     */
    fun addPhoto(photo: PreparedPhoto, caption: String, remember: Boolean, session: Long = _state.value.session) {
        if (!isCurrentSession(session)) return
        val text = caption.trim()
        if (remember && text.isEmpty()) return
        val identity = currentIdentity() ?: return
        // Loaded first: loading cleans up photos nothing uses yet.
        loadOffline()
        val name = "local-${UUID.randomUUID()}"
        activeScope.launch {
            withContext(Dispatchers.IO) {
                offlineStore.savePhoto(identity, name, thumb = false, jpeg = photo.jpeg)
                offlineStore.savePhoto(identity, name, thumb = true, jpeg = photo.thumb)
            }
            if (!isCurrentSession(session)) return@launch
            photos.put(name, photo)
            queue {
                val ref = PhotoRef(offline.newClientId(), name, thumb = true)
                it + PendingOp.AddPhoto(offline.newClientId(), ref, text, store.userName, remember)
            }
        }
    }

    /** Renames a remembered photo; every item that uses it follows. */
    fun relabelPhoto(photo: LibraryPhoto, label: String) {
        val newLabel = label.trim()
        if (newLabel.isEmpty() || newLabel.length > MAX_TEXT_LENGTH || newLabel == photo.label) return
        queue { PendingOps.relabel(it, photo.id, newLabel) }
    }

    /** Removes a photo from the library; items on the list keep it. */
    fun forgetPhoto(photo: LibraryPhoto) {
        queue { PendingOps.forget(it, photo.id) }
    }

    suspend fun thumbnail(name: String, hasThumb: Boolean): ImageBitmap? =
        photos.thumbnail(name, hasThumb, _state.value.session)

    suspend fun fullImage(name: String): ImageBitmap? = photos.fullImage(name, _state.value.session)

    fun refreshNow() {
        // Initial connect failed: no poll loop yet -> full reconnect.
        if (client == null || pollJob == null) {
            connect()
            return
        }
        val session = _state.value.session
        activeScope.launch {
            _state.update { it.copy(refreshing = true) }
            refresh()
            if (isCurrentSession(session)) _state.update { it.copy(refreshing = false) }
        }
    }

    override fun onCleared() {
        activeScope.cancel()
        connectionJob?.cancel()
        client?.close()
    }

    companion object {
        /** Server limit for list names. */
        const val MAX_LIST_NAME = 60

        /** Server limit for lists in one share bundle. */
        const val MAX_BUNDLE_LISTS = 20

        /** Server limit for item texts and photo labels. */
        const val MAX_TEXT_LENGTH = 200
    }
}

class ShoppingListViewModelFactory(
    private val store: SettingsStore,
    private val offlineStore: OfflineStore = OfflineStore.None,
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T =
        ShoppingListViewModel(store, offlineStore = offlineStore) as T
}

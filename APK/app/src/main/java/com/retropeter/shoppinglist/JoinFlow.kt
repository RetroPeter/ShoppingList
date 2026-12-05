package com.retropeter.shoppinglist

import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Joining by link: the confirmation of a list link ([UiState.pendingJoin])
 * and the choice of lists of a bundle link ([UiState.pendingBundle]).
 * [open] switches to a list, [message] shows a snackbar.
 */
internal class JoinFlow(
    private val host: FlowHost,
    private val store: AppSettings,
    private val servers: ServerResolver,
    private val open: (FollowedList) -> Unit,
    private val message: (UiMessage) -> Unit,
) {
    private val state get() = host.state
    private var joinJob: Job? = null
    private var bundleJob: Job? = null

    private fun Throwable.mapError(user: Boolean = false, retry: (() -> Unit)? = null) = host.mapError(this, user, retry)

    /** Deep link `shoppinglist://join`: always asks first. */
    fun openLink(link: String) {
        if (openBundle(link)) return
        val target = ShareLinks.parse(link)
        if (target == null) {
            message(UiMessage.InvalidLink)
            return
        }
        if (isCurrent(target)) return
        reset()
        state.update { it.copy(pendingJoin = PendingJoin(code = target.code), pendingBundle = null) }
        val session = state.value.session
        joinJob = host.listScope.launch {
            tryOrElse({
                val (url, list) = servers.resolve(target)
                if (!host.isCurrentSession(session)) return@launch
                if (url == store.apiUrl && target.code == store.listCode) {
                    state.update { it.copy(pendingJoin = null) }
                    return@launch
                }
                state.update { it.copy(pendingJoin = it.pendingJoin?.copy(apiUrl = url, name = list.name)) }
            }) { e ->
                if (!host.isCurrentSession(session)) return@launch
                val error = e.mapError(user = true) { openLink(link) }
                state.update { it.copy(pendingJoin = it.pendingJoin?.copy(error = error)) }
            }
        }
    }

    private fun isCurrent(target: JoinTarget): Boolean =
        target is JoinTarget.Direct && target.code == store.listCode &&
            (target.apiUrl ?: store.apiUrl) == store.apiUrl

    fun confirmJoin() {
        val pending = state.value.pendingJoin ?: return
        val url = pending.apiUrl ?: return
        val name = pending.name ?: return
        open(FollowedList(ListIdentity(url, pending.code), name))
    }

    fun cancelJoin() {
        joinJob?.cancel()
        state.update { it.copy(pendingJoin = null) }
    }

    /**
     * A bundle link (deep link or pasted): asks which lists to join. [url]
     * serves a `shoppinglist://join` link without API. False = no bundle link.
     */
    fun openBundle(input: String, url: String = store.apiUrl): Boolean {
        val target = ShareLinks.parseBundle(input) ?: return false
        reset()
        state.update {
            it.copy(pendingBundle = PendingBundle(), pendingJoin = null, startError = null, listConnectionError = null)
        }
        val session = state.value.session
        bundleJob = host.listScope.launch {
            tryOrElse({
                val api = target.apiUrl ?: target.lookupBase?.let { servers.lookupApiUrl(it) } ?: servers.resolve(url)
                val response = host.withClient(api, null) { it.bundle(target.token) }
                if (!host.isCurrentSession(session)) return@launch
                val known = store.followedLists.lists.map { it.identity }.toSet()
                val fresh = response.lists.mapNotNull { list ->
                    ShareLinks.normalizeCode(list.code)?.let { FollowedList(ListIdentity(api, it), list.name) }
                }.distinctBy { it.identity }.filterNot { it.identity in known }
                state.update { it.copy(pendingBundle = it.pendingBundle?.copy(apiUrl = api, lists = fresh)) }
            }) { e ->
                if (!host.isCurrentSession(session)) return@launch
                val error = e.mapError(user = true) { openBundle(input, url) }
                state.update { it.copy(pendingBundle = it.pendingBundle?.copy(error = error)) }
            }
        }
        return true
    }

    /** Saves the chosen lists of the bundle in its order and activates the first of them. */
    fun confirmBundle(codes: List<String>) {
        val chosen = state.value.pendingBundle?.lists?.filter { it.identity.code in codes }.orEmpty()
        val first = chosen.firstOrNull() ?: return
        store.followedLists = store.followedLists.addAll(chosen)
        state.update { it.copy(pendingBundle = null) }
        open(first)
    }

    fun cancelBundle() {
        bundleJob?.cancel()
        state.update { it.copy(pendingBundle = null) }
    }

    /** Another list opened: drop running lookups. */
    fun reset() {
        joinJob?.cancel()
        bundleJob?.cancel()
    }
}

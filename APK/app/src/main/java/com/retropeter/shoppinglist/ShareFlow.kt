package com.retropeter.shoppinglist

import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Share dialog ([UiState.share]): lists of the active server, the selection and its link. */
internal class ShareFlow(private val host: FlowHost) {
    private val state get() = host.state
    private var job: Job? = null

    /** Bundle links of the open dialog, by selection. */
    private val bundleLinks = mutableMapOf<List<String>, String>()

    private fun Throwable.mapError(user: Boolean = false, retry: (() -> Unit)? = null) = host.mapError(this, user, retry)

    private val shareBase: String get() = state.value.info?.shareUrl ?: state.value.apiUrl

    /** Opens the dialog with all lists of the active server selected (at most [ShoppingListViewModel.MAX_BUNDLE_LISTS]). */
    fun open() {
        val s = state.value
        val code = s.code ?: return
        val same = s.followedLists.filter { it.identity.apiUrl == s.apiUrl }
        val candidates = same.filter { it.identity.code == code } + same.filterNot { it.identity.code == code }
        bundleLinks.clear()
        update(ShareState(candidates, candidates.take(ShoppingListViewModel.MAX_BUNDLE_LISTS).map { it.identity.code }))
    }

    fun toggle(code: String) {
        val share = state.value.share ?: return
        val on = code in share.selected
        if (!on && share.selected.size >= ShoppingListViewModel.MAX_BUNDLE_LISTS) return
        val chosen = share.candidates.map { it.identity.code }
            .filter { if (it == code) !on else it in share.selected }
        update(share.copy(selected = chosen))
    }

    fun close() {
        job?.cancel()
        bundleLinks.clear()
        state.update { it.copy(share = null) }
    }

    /**
     * Shows [share] with the link of its selection: one list = its list
     * link, several = a bundle, created once per selection while the
     * dialog is open.
     */
    private fun update(share: ShareState) {
        job?.cancel()
        val selected = share.selected
        val known = when (selected.size) {
            0 -> null
            1 -> ShareLinks.buildLink(shareBase, selected[0])
            else -> bundleLinks[selected]
        }
        state.update { it.copy(share = share.copy(link = known, error = null)) }
        if (known != null || selected.isEmpty()) return
        val url = state.value.apiUrl
        val base = shareBase
        val session = state.value.session
        job = host.listScope.launch {
            tryOrElse({
                val token = host.withClient(url, null) { it.createBundle(selected) }
                if (!host.isCurrentSession(session)) return@launch
                val link = ShareLinks.buildBundleLink(base, token)
                bundleLinks[selected] = link
                state.update { s -> s.copy(share = s.share?.let { if (it.selected == selected) it.copy(link = link) else it }) }
            }) { e ->
                if (!host.isCurrentSession(session)) return@launch
                val error = e.mapError(user = true) { state.value.share?.let(::update) }
                state.update { s -> s.copy(share = s.share?.let { if (it.selected == selected) it.copy(error = error) else it }) }
            }
        }
    }

    /** Another list opened: drop a running request and the links of the old one. */
    fun reset() {
        job?.cancel()
        bundleLinks.clear()
    }
}

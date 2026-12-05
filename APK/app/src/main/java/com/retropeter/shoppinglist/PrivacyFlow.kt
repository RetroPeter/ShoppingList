package com.retropeter.shoppinglist

import java.util.Locale
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** The privacy notice of the configured server, shown full-screen ([UiState.privacy]). */
internal class PrivacyFlow(private val host: FlowHost, private val store: AppSettings) {
    private val state get() = host.state

    private fun Throwable.mapError(user: Boolean = false, retry: (() -> Unit)? = null) = host.mapError(this, user, retry)

    /** Menu entry: shows the notice of the configured server. */
    fun show() {
        val info = state.value.info
        if (info != null) {
            val hash = info.privacy?.hash
            if (hash == null) {
                state.update {
                    it.copy(privacy = PrivacyState(required = false, hash = null, loading = false, unavailable = true))
                }
            } else {
                open(required = false, hash = hash)
            }
            return
        }
        // Info not loaded yet (offline at start): fetch it first.
        val url = store.apiUrl
        val session = state.value.session
        state.update { it.copy(privacy = PrivacyState(required = false, hash = null)) }
        host.listScope.launch {
            tryOrElse({
                val fresh = host.withClient(url, null) { it.info() }
                if (!host.isCurrentSession(session) || url != store.apiUrl) return@launch
                state.update { it.copy(info = fresh) }
                val hash = fresh.privacy?.hash
                if (hash == null) {
                    state.update {
                        it.copy(privacy = it.privacy?.copy(loading = false, unavailable = true))
                    }
                } else {
                    open(required = false, hash = hash)
                }
            }) { e ->
                if (!host.isCurrentSession(session) || url != store.apiUrl) return@launch
                state.update { it.copy(privacy = it.privacy?.copy(loading = false, error = e.mapError(user = true, retry = ::retry))) }
            }
        }
    }

    fun open(required: Boolean, hash: String) {
        val url = store.apiUrl
        val session = state.value.session
        state.update { it.copy(privacy = PrivacyState(required = required, hash = hash)) }
        host.listScope.launch {
            tryOrElse({
                val text = host.withClient(url, null) { it.privacy(privacyLanguage()) }
                if (!host.isCurrentSession(session) || url != store.apiUrl) return@launch
                state.update { s ->
                    s.copy(privacy = s.privacy?.takeIf { it.hash == hash }?.copy(markdown = text, loading = false))
                }
            }) { e ->
                if (!host.isCurrentSession(session) || url != store.apiUrl) return@launch
                state.update { s ->
                    s.copy(privacy = s.privacy?.takeIf { it.hash == hash }?.copy(loading = false, error = e.mapError(user = true, retry = ::retry)))
                }
            }
        }
    }

    /** The server bundles German and English. */
    private fun privacyLanguage(): String = if (Locale.getDefault().language == "de") "de" else "en"

    /** "Understood": information, not consent - only remembers that it was shown. */
    fun dismiss() {
        val privacy = state.value.privacy ?: return
        if (privacy.hash != null && privacy.markdown != null) {
            store.setAcceptedPrivacyHash(store.apiUrl, privacy.hash)
        }
        state.update { it.copy(privacy = null) }
    }

    fun retry() {
        val privacy = state.value.privacy ?: return
        if (privacy.hash != null) open(privacy.required, privacy.hash) else show()
    }
}

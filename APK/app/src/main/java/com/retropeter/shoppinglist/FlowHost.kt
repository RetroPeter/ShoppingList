package com.retropeter.shoppinglist

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * What the parts split off the ViewModel (dialog flows, joining, server
 * lookup, upload) need from it. Implemented privately there, so nothing of
 * it is public.
 */
internal interface FlowHost {
    val state: MutableStateFlow<UiState>

    /** Scope of the open list: cancelled whenever another list opens. */
    val listScope: CoroutineScope

    fun isCurrentSession(session: Long): Boolean

    /** A short-lived client for one call to [url]. */
    suspend fun <T> withClient(url: String, code: String?, block: suspend (ShoppingListClient) -> T): T

    /** [toAppError] that may open the certificate prompt; [retry] runs once the certificate is trusted. */
    fun mapError(error: Throwable, user: Boolean = false, retry: (() -> Unit)? = null): AppError
}

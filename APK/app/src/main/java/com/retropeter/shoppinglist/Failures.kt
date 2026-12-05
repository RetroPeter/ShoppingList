package com.retropeter.shoppinglist

import kotlinx.coroutines.CancellationException

/**
 * `try { block } catch (e: Exception) { onFailure(e) }` that never swallows
 * cancellation: a cancelled coroutine has to stop, not report an error.
 * Inline, so `return@launch`, `continue` and suspend calls work in both lambdas.
 */
internal inline fun <T> tryOrElse(block: () -> T, onFailure: (Exception) -> T): T =
    try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        onFailure(e)
    }

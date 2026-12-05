package com.retropeter.shoppinglist

import io.ktor.client.call.NoTransformationFoundException
import io.ktor.client.plugins.ResponseException
import io.ktor.http.HttpHeaders
import io.ktor.serialization.ContentConvertException
import kotlinx.serialization.SerializationException

/**
 * Error classes instead of ready-made text: the ViewModel has no Context,
 * the UI turns these into localized strings.
 */
sealed interface AppError {
    data class Unreachable(val detail: String?) : AppError

    /** Answer that is not our JSON, e.g. a proxy catch-all page. */
    data object InvalidResponse : AppError
    data class Transfer(val failure: TransferFailure) : AppError

    /** 404 list_not_found: wrong code, or the server removed the list after inactivity. */
    data object ListNotFound : AppError

    /** 429: too many requests (e.g. list creations per hour). */
    data class RateLimited(val retryAfterSeconds: Long?) : AppError

    /** Join input is neither a list code nor a share link. */
    data object InvalidCode : AppError

    /** 409 photo_limit: the list remembers as many photos as the server allows. */
    data object PhotoLimit : AppError

    /** 404 photo not found: the photo was deleted (e.g. undo too late) or forgotten meanwhile. */
    data object PhotoGone : AppError

    /** TLS certificate not trusted (self-signed, or changed since it was pinned). */
    data class UntrustedCertificate(val cert: ServerCert) : AppError

    /** 404 bundle_not_found: the bundle link expired or all its lists are gone. */
    data object BundleNotFound : AppError

    /** The server cannot create share bundles (no /bundles endpoint). */
    data object BundlesUnsupported : AppError
    data class Http(val status: Int) : AppError
}

fun Throwable.toAppError(): AppError {
    // Anywhere in the cause chain: the HTTP engine may wrap it.
    generateSequence(this) { it.cause }.filterIsInstance<UntrustedCertificateException>().firstOrNull()
        ?.let { return AppError.UntrustedCertificate(it.cert) }
    return toPlainAppError()
}

private fun Throwable.toPlainAppError(): AppError = when (this) {
    is TransferException -> AppError.Transfer(failure)
    is ListNotFoundException -> AppError.ListNotFound
    is PhotoLimitException -> AppError.PhotoLimit
    is PhotoNotFoundException -> AppError.PhotoGone
    is BundleNotFoundException -> AppError.BundleNotFound
    is BundlesUnsupportedException -> AppError.BundlesUnsupported
    is ResponseException -> when (val code = response.status.value) {
        429 -> AppError.RateLimited(response.headers[HttpHeaders.RetryAfter]?.toLongOrNull())
        else -> AppError.Http(code)
    }
    is NoTransformationFoundException,
    is ContentConvertException,
    is SerializationException,
    -> AppError.InvalidResponse
    else -> AppError.Unreachable(message ?: this::class.simpleName)
}

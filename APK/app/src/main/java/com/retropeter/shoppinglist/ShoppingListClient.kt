package com.retropeter.shoppinglist

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.ClientRequestException
import io.ktor.client.plugins.HttpResponseValidator
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.ByteArrayContent
import io.ktor.http.contentType
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.json.Json as KxJson

/** Header that carries the list code - never put it into a path or query. */
const val LIST_HEADER = "X-ShoppingList-List"
const val TARGET_LIST_HEADER = "X-ShoppingList-Target-List"
const val BUNDLE_HEADER = "X-ShoppingList-Bundle"

/** 404 `{"detail":"list_not_found"}`: unknown/invalid code or the list was removed. */
class ListNotFoundException : Exception("list_not_found")

/** 404 `{"detail":"photo not found"}`: the photo does not exist (deleted) or is not remembered. */
class PhotoNotFoundException : Exception("photo not found")

/** 409 `{"detail":"photo_limit"}`: the list already remembers as many photos as the server allows. */
class PhotoLimitException : Exception("photo_limit")

/** 404 `{"detail":"bundle_not_found"}`: expired, unknown, or all its lists are gone. */
class BundleNotFoundException : Exception("bundle_not_found")

/** The server has no `/bundles` endpoint: it can only share single lists. */
class BundlesUnsupportedException : Exception("bundles_unsupported")

/**
 * HTTP client for one API URL. [code] = the list all list-scoped requests
 * go to; null for the list-independent calls (info, privacy, create).
 */
class ShoppingListClient(baseUrl: String, private val code: String?, suppliedEngine: HttpClientEngine? = null) {

    private val json: KxJson = KxJson {
        ignoreUnknownKeys = true
        encodeDefaults = true
        // Unset optional fields stay out of the body (PATCH changes only what is sent).
        explicitNulls = false
    }

    private val engine = suppliedEngine ?: OkHttp.create { config { CertTrust.install(this) } }
    private val http: HttpClient = HttpClient(engine) {
        expectSuccess = true
        install(ContentNegotiation) {
            json(json)
        }
        install(HttpTimeout) {
            requestTimeoutMillis = 40_000
            connectTimeoutMillis = 10_000
            // The long poll stays open up to 25s without a single byte -
            // without an explicit socket timeout the engine may cut it.
            socketTimeoutMillis = 40_000
        }
        HttpResponseValidator {
            // Typed errors for the details the app reacts to; other 404s/409s
            // (item gone, image gone) stay plain ResponseExceptions.
            handleResponseExceptionWithRequest { cause, _ ->
                val e = cause as? ClientRequestException ?: return@handleResponseExceptionWithRequest
                val status = e.response.status
                if (status != HttpStatusCode.NotFound && status != HttpStatusCode.Conflict) {
                    return@handleResponseExceptionWithRequest
                }
                val detail = runCatching {
                    json.decodeFromString<ErrorResponse>(e.response.bodyAsText()).detail
                }.getOrNull()
                when (detail) {
                "transfer_duplicate" -> throw TransferException(TransferFailure.DUPLICATE)
                "transfer_changed" -> throw TransferException(TransferFailure.CHANGED)
                "transfer_expired" -> throw TransferException(TransferFailure.EXPIRED)
                "transfer_not_found" -> throw TransferException(TransferFailure.NOT_FOUND)
                "transfer_target_not_found" -> throw TransferException(TransferFailure.TARGET_GONE)
                    "list_not_found" -> throw ListNotFoundException()
                    "bundle_not_found" -> throw BundleNotFoundException()
                    "photo not found" -> throw PhotoNotFoundException()
                    "photo_limit" -> throw PhotoLimitException()
                }
            }
        }
        defaultRequest {
            if (code != null) header(LIST_HEADER, code)
        }
    }

    /** Paths are relative to the API URL (it may carry a prefix). */
    private val base = baseUrl.trimEnd('/')

    suspend fun info(): ServerInfo =
        http.get("$base/info").body()

    suspend fun words(): WordList =
        http.get("$base/words").body()

    /** Rendered markdown of the privacy notice; [lang] = `de` or `en`. */
    suspend fun privacy(lang: String): String =
        http.get("$base/privacy") { parameter("lang", lang) }.bodyAsText()

    suspend fun createList(name: String): CreateListResponse =
        http.post("$base/lists") {
            contentType(ContentType.Application.Json)
            setBody(NamePayload(name))
        }.body()

    suspend fun list(): ListResponse =
        http.get("$base/list").body()

    suspend fun renameList(name: String): RenameResponse =
        http.patch("$base/list") {
            contentType(ContentType.Application.Json)
            setBody(NamePayload(name))
        }.body()

    /** Deletes the whole list on the server for everyone who has its code. */
    suspend fun deleteList() {
        http.delete("$base/list")
    }

    suspend fun add(text: String, author: String): AddResponse =
        http.post("$base/items") {
            contentType(ContentType.Application.Json)
            setBody(AddPayload(text = text, author = author))
        }.body()

    /** One item with a photo of the list; null [text] = the photo's label. */
    suspend fun addWithPhoto(photoId: Long, text: String?, author: String): AddResponse =
        http.post("$base/items") {
            contentType(ContentType.Application.Json)
            setBody(AddPayload(text = text, author = author, photoId = photoId))
        }.body()

    /** Text and/or remember flag of an item; null = leave as is. */
    suspend fun update(id: Long, text: String?, persist: Boolean?): Item =
        http.patch("$base/items/$id") {
            contentType(ContentType.Application.Json)
            setBody(PatchPayload(text = text, persist = persist))
        }.body()

    suspend fun move(id: Long, after: Long?) {
        http.post("$base/items/$id/move") {
            contentType(ContentType.Application.Json)
            setBody(MovePayload(after))
        }
    }

    suspend fun setDone(id: Long, done: Boolean): Item =
        http.patch("$base/items/$id") {
            contentType(ContentType.Application.Json)
            setBody(PatchPayload(done = done))
        }.body()

    suspend fun clearDone(): ClearResponse =
        http.delete("$base/items") { parameter("done", true) }.body()

    /** Raw JPEG body; caption, author and the remember flag travel as query parameters. */
    suspend fun addPhoto(jpeg: ByteArray, caption: String, author: String, persist: Boolean): PhotoUploadResponse =
        http.post("$base/photos") {
            parameter("text", caption)
            parameter("author", author)
            parameter("persist", persist)
            // OutgoingContent bypasses ContentNegotiation (no JSON wrapping).
            setBody(ByteArrayContent(jpeg, ContentType.Image.JPEG))
        }.body()

    suspend fun uploadThumbnail(photoId: Long, jpeg: ByteArray): OkResponse =
        http.put("$base/photos/$photoId/thumb") {
            setBody(ByteArrayContent(jpeg, ContentType.Image.JPEG))
        }.body()

    /** Renames a remembered photo and every item that uses it. */
    suspend fun relabelPhoto(photoId: Long, label: String): LabelResponse =
        http.patch("$base/photos/$photoId") {
            contentType(ContentType.Application.Json)
            setBody(LabelPayload(label))
        }.body()

    /** Removes a photo from the library; items keep it. */
    suspend fun forgetPhoto(photoId: Long): OkResponse =
        http.delete("$base/photos/$photoId").body()

    /** [thumb]: the thumbnail (the full image when the photo has none). */
    suspend fun image(name: String, thumb: Boolean): ByteArray =
        http.get("$base/images/$name") { if (thumb) parameter("size", "thumb") }.body()

    suspend fun delete(id: Long) {
        http.delete("$base/items/$id")
    }

    suspend fun transfer(item: Item, targetCode: String, text: String, persist: Boolean?, operation: String): TransferResult {
        return transferRequest {
            http.post("$base/items/${item.id}/transfer") {
                header(TARGET_LIST_HEADER, targetCode)
                contentType(ContentType.Application.Json)
                setBody(TransferPayload(operation, item, text, persist))
            }.body<TransferResult>()
        }
    }

    suspend fun undoTransfer(itemId: Long, targetCode: String, operation: String) {
        transferRequest {
            http.post("$base/items/$itemId/transfer/undo") {
                header(TARGET_LIST_HEADER, targetCode)
                contentType(ContentType.Application.Json)
                setBody(TransferUndoPayload(operation))
            }
        }
    }

    private suspend fun <T> transferRequest(block: suspend () -> T): T {
        try { return block() }
        catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (e: io.ktor.client.plugins.ResponseException) {
            if (e.response.status == HttpStatusCode.NotFound) {
                val detail = runCatching { json.decodeFromString<ErrorResponse>(e.response.bodyAsText()).detail }.getOrNull()
                throw TransferException(if (detail == "item not found") TransferFailure.CHANGED else TransferFailure.UNAVAILABLE)
            }
            throw e
        }
        catch (e: Exception) {
            if (e is TransferException || e is ListNotFoundException || e.toAppError() is AppError.UntrustedCertificate) throw e
            // Same operation ID on retry: a lost success response never moves twice.
            return block()
        }
    }

    /** Token of a new share bundle; [codes] travel in the body only. */
    suspend fun createBundle(codes: List<String>): String = try {
        http.post("$base/bundles") {
            contentType(ContentType.Application.Json)
            setBody(BundlePayload(codes))
        }.body<BundleCreated>().token
    } catch (e: io.ktor.client.plugins.ResponseException) {
        // list_not_found is already a typed exception; any other 404 = route missing.
        if (e.response.status == HttpStatusCode.NotFound) throw BundlesUnsupportedException()
        throw e
    }

    suspend fun bundle(token: String): BundleResponse =
        http.get("$base/bundle") { header(BUNDLE_HEADER, token) }.body()

    suspend fun events(since: Long): Long =
        http.get("$base/events") { parameter("since", since) }.body<EventsResponse>().revision

    fun close() {
        http.close()
        engine.close()
    }
}

/** Runs [block] with a short-lived client and closes it afterwards. */
suspend fun <T> withClient(url: String, code: String?, block: suspend (ShoppingListClient) -> T): T {
    val client = ShoppingListClient(url, code)
    return try {
        block(client)
    } finally {
        client.close()
    }
}

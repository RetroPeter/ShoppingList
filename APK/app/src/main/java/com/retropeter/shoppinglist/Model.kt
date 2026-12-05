package com.retropeter.shoppinglist

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class Item(
    val id: Long,
    val text: String,
    val emoji: String? = null,
    @SerialName("created_at") val createdAt: Long = 0L,
    /** Who added the item; null when the client sent no name. */
    val author: String? = null,
    /** Checked off: shown struck through at the end of the list. */
    val done: Boolean = false,
    /** Photo items: the photo; text is the caption. */
    val photo: PhotoRef? = null,
) {
    /**
     * Text as typed, emoji in front: the server takes the emoji out again
     * (resolve), so sending this back keeps a typed emoji (undo).
     */
    val displayText: String
        get() = listOfNotNull(emoji, text.trim().ifEmpty { null }).joinToString(" ")
}

/** Photo of an item. [thumb]: the server has a thumbnail (else `size=thumb` serves the full image). */
@Serializable
data class PhotoRef(val id: Long, val name: String, val thumb: Boolean = false)

/** Remembered photo of the list: offered as a suggestion when adding. [label] in display form, emoji in front (e.g. "🦄 Käse"). */
@Serializable
data class LibraryPhoto(
    val id: Long,
    val name: String,
    val label: String,
    val thumb: Boolean = false,
    @SerialName("created_at") val createdAt: Long = 0L,
)

/** GET /list: name (shown as the title), items, remembered photos and revision from one snapshot. */
@Serializable
data class ListResponse(
    val name: String,
    val items: List<Item>,
    /** Newest first. */
    val photos: List<LibraryPhoto>,
    val revision: Long,
)

/** POST /lists: the server generates the code. */
@Serializable
data class CreateListResponse(val code: String, val name: String)

/** PATCH /list. */
@Serializable
data class RenameResponse(val name: String, val revision: Long)

@Serializable
data class NamePayload(val name: String)

/** GET /info (no list code needed). */
@Serializable
data class ServerInfo(
    val version: String? = null,
    /** Public API URL when the server knows it; null = the URL the client used. */
    @SerialName("api_url") val apiUrl: String? = null,
    /** Base for share links; null = the API URL. */
    @SerialName("share_url") val shareUrl: String? = null,
    /** null = the server provides no privacy notice. */
    val privacy: PrivacyInfo? = null,
    /** Changes with the word list (GET /words). */
    @SerialName("words_hash") val wordsHash: String? = null,
)

/** A word the server knows, for autocompletion. */
@Serializable
data class Word(val word: String, val emoji: String)

/** GET /words; also the cached copy (with the server it came from). */
@Serializable
data class WordList(val hash: String, val words: List<Word>, val url: String = "")

@Serializable
data class PrivacyInfo(val hash: String)

@Serializable
data class AddResponse(
    val created: List<Item>,
    val skipped: Int,
    val revision: Long,
)

/** POST /photos. [photoLimitReached]: remembering was asked for, but the list is at its limit. */
@Serializable
data class PhotoUploadResponse(
    val created: List<Item>,
    val skipped: Int,
    val revision: Long,
    @SerialName("photo_limit_reached") val photoLimitReached: Boolean = false,
)

@Serializable
data class EventsResponse(val revision: Long)

@Serializable
data class OkResponse(val ok: Boolean, val revision: Long)

/** POST /items/{id}/move: right after [after]; null (not sent) = to the top. */
@Serializable
data class MovePayload(val after: Long? = null)

/** PATCH /items/{id}: only the set fields change (null fields are not sent). */
@Serializable
data class PatchPayload(
    val text: String? = null,
    val done: Boolean? = null,
    /** Photo items: remember the photo (label = item text) or remove it from the library. */
    val persist: Boolean? = null,
)

@Serializable
data class ClearResponse(val ok: Boolean, val removed: Int, val revision: Long)

/** POST /items: text (bulk), or one item with a library photo ([photoId]; text defaults to its label). */
@Serializable
data class AddPayload(
    val text: String? = null,
    val author: String,
    @SerialName("photo_id") val photoId: Long? = null,
)

/** PATCH /photos/{id}. */
@Serializable
data class LabelPayload(val label: String)

@Serializable
data class LabelResponse(val photo: LibraryPhoto, val revision: Long)

/** Error body of FastAPI: `{"detail": "list_not_found"}`. */
@Serializable
data class ErrorResponse(val detail: String? = null)


@Serializable
data class TransferPayload(
    @SerialName("operation_id") val operationId: String,
    val expected: Item,
    val text: String,
    val persist: Boolean? = null,
)

@Serializable
data class TransferResult(
    @SerialName("operation_id") val operationId: String,
    val item: Item,
    val revision: Long,
    @SerialName("target_revision") val targetRevision: Long,
)

@Serializable
data class TransferUndoPayload(@SerialName("operation_id") val operationId: String)

enum class TransferFailure { DUPLICATE, CHANGED, EXPIRED, NOT_FOUND, TARGET_GONE, UNAVAILABLE, OTHER_SERVER }
class TransferException(val failure: TransferFailure) : Exception(failure.name)

@Serializable
data class BundlePayload(val codes: List<String>)

@Serializable
data class BundleCreated(val token: String)

@Serializable
data class BundleList(val code: String, val name: String)

@Serializable
data class BundleResponse(val lists: List<BundleList>)

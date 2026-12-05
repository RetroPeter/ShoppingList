package com.retropeter.shoppinglist

import androidx.compose.ui.graphics.ImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Photos of the open list: from memory, from this phone, else from the
 * server - a downloaded photo is kept on the phone, so it shows offline too.
 * [list] and [client] belong to the open list ([client] is null offline or
 * for a local list); [isCurrent] rejects results after a list switch.
 */
internal class PhotoLoader(
    private val store: OfflineStore,
    private val list: () -> ListIdentity?,
    private val client: () -> ShoppingListClient?,
    private val isCurrent: (Long) -> Boolean,
) {
    private val images = ImageCache()

    /**
     * Thumbnail for list, suggestions and library. Without a server
     * thumbnail ([hasThumb] false) this is the full image - fetched and
     * cached as such, so the viewer reuses the bytes - decoded down to
     * thumbnail size.
     */
    suspend fun thumbnail(name: String, hasThumb: Boolean, session: Long): ImageBitmap? {
        images.thumbnail(name, hasThumb)?.let { return it }
        val bytes = load(name, thumb = hasThumb) ?: return null
        val bitmap = withContext(Dispatchers.Default) { PhotoProcessor.decode(bytes, THUMB_DECODE_SIDE) }
        if (!isCurrent(session)) return null
        bitmap?.let { images.putThumbnail(name, hasThumb, it) }
        return bitmap
    }

    /** Full size for the viewer, the thumbnail when only that is on the phone (offline); not cached as bitmap. */
    suspend fun fullImage(name: String, session: Long): ImageBitmap? {
        val bytes = load(name, thumb = false) ?: load(name, thumb = true) ?: return null
        val bitmap = withContext(Dispatchers.Default) { PhotoProcessor.decode(bytes, 2048) }
        return bitmap.takeIf { isCurrent(session) }
    }

    /** Our own photo: no need to load it again. */
    fun put(name: String, photo: PreparedPhoto) = images.putUpload(name, photo.jpeg, photo.thumb)

    fun clear() = images.clear()

    /** Bytes of [name]; null on any failure or after a list switch. */
    private suspend fun load(name: String, thumb: Boolean): ByteArray? = images.bytes(name, thumb) {
        val identity = list() ?: return@bytes null
        withContext(Dispatchers.IO) { store.photo(identity, name, thumb) } ?: download(identity, name, thumb)
    }

    private suspend fun download(identity: ListIdentity, name: String, thumb: Boolean): ByteArray? {
        val client = client() ?: return null
        val bytes = tryOrElse({ client.image(name, thumb) }) { _ -> return null }
        if (client !== client() || identity != list()) return null
        withContext(Dispatchers.IO) { store.savePhoto(identity, name, thumb, bytes) }
        return bytes
    }

    private companion object {
        /** Thumbnails are 256 px; bitmaps decoded for thumbnail use are capped to that. */
        const val THUMB_DECODE_SIDE = 256
    }
}

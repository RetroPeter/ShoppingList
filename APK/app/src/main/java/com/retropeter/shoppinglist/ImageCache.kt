package com.retropeter.shoppinglist

import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap

/**
 * Photos of the open list: raw JPEGs by byte size, decoded thumbnails
 * (max. 256 px) by count, both keyed by name + size. Image names are random
 * and never reused, so entries never go stale. Created lazily: tests and
 * lists without photos never allocate the caches.
 */
internal class ImageCache {
    private val bytesDelegate = lazy {
        object : LruCache<String, ByteArray>(24 * 1024 * 1024) {
            override fun sizeOf(key: String, value: ByteArray) = value.size
        }
    }
    private val bytes by bytesDelegate
    private val bitmapsDelegate = lazy { LruCache<String, ImageBitmap>(160) }
    private val bitmaps by bitmapsDelegate

    /**
     * The bytes of [name], from the cache or [fetch]. [thumb] = `size=thumb`;
     * only asked for when the server has one, so the bytes under a key are
     * always what the key says. Nothing is cached when [fetch] returns null.
     */
    suspend fun bytes(name: String, thumb: Boolean, fetch: suspend () -> ByteArray?): ByteArray? {
        val key = key(name, thumb)
        bytes.get(key)?.let { return it }
        return fetch()?.also { bytes.put(key, it) }
    }

    /** Our own upload: no need to download it again. */
    fun putUpload(name: String, jpeg: ByteArray, thumb: ByteArray) {
        bytes.put(key(name, thumb = false), jpeg)
        bytes.put(key(name, thumb = true), thumb)
    }

    /** Separate keys per size: once the thumbnail exists, it replaces the full-image fallback. */
    fun thumbnail(name: String, hasThumb: Boolean): ImageBitmap? = bitmaps.get(key(name, hasThumb))

    fun putThumbnail(name: String, hasThumb: Boolean, bitmap: ImageBitmap) {
        bitmaps.put(key(name, hasThumb), bitmap)
    }

    fun clear() {
        if (bytesDelegate.isInitialized()) bytes.evictAll()
        if (bitmapsDelegate.isInitialized()) bitmaps.evictAll()
    }

    private fun key(name: String, thumb: Boolean): String = if (thumb) "$name thumb" else "$name full"
}

package com.retropeter.shoppinglist

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.net.Uri
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.createBitmap
import androidx.core.graphics.scale
import androidx.exifinterface.media.ExifInterface
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Display transform for an EXIF orientation tag: mirror horizontally
 * (if [mirror]) first, then rotate clockwise by [rotation] degrees.
 */
data class ExifTransform(val rotation: Int, val mirror: Boolean) {
    val isIdentity: Boolean get() = rotation == 0 && !mirror
}

/** EXIF orientation 1-8 (TIFF tag 0x0112); anything else counts as upright. */
fun exifTransform(orientation: Int): ExifTransform = when (orientation) {
    2 -> ExifTransform(rotation = 0, mirror = true)
    3 -> ExifTransform(rotation = 180, mirror = false)
    4 -> ExifTransform(rotation = 180, mirror = true)
    5 -> ExifTransform(rotation = 270, mirror = true)
    6 -> ExifTransform(rotation = 90, mirror = false)
    7 -> ExifTransform(rotation = 90, mirror = true)
    8 -> ExifTransform(rotation = 270, mirror = false)
    else -> ExifTransform(rotation = 0, mirror = false)
}

/** Upload-ready photo: [jpeg] for `POST /photos`, [thumb] for `PUT /photos/{id}/thumb`. */
class PreparedPhoto(val jpeg: ByteArray, val thumb: ByteArray)

/** Photo preparation for upload and decoding for display. */
object PhotoProcessor {
    /** Longest side of an uploaded photo: sharp on phones, ~0.3 MB as JPEG. */
    private const val MAX_SIDE = 1600
    private const val JPEG_QUALITY = 85

    /** Thumbnail for list, suggestions and library grid. */
    private const val THUMB_SIDE = 256
    private const val THUMB_QUALITY = 75

    /**
     * Picked or captured photo -> upright JPEG, max. [MAX_SIDE] px, plus
     * its thumbnail. Re-encoding drops all metadata.
     * Blocking (file I/O + decoding): call on Dispatchers.IO.
     */
    fun prepare(resolver: ContentResolver, uri: Uri): PreparedPhoto {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        require(bounds.outWidth > 0 && bounds.outHeight > 0) { "not an image" }

        // Power-of-two subsampling while decoding keeps a 50 MP photo
        // from ever landing in memory at full size.
        val decoded = resolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, sampled(bounds, MAX_SIDE))
        } ?: error("cannot decode image")

        // Camera photos are often stored sideways plus an EXIF orientation;
        // the server and other phones only see pixels, so bake it in.
        val transform = resolver.openInputStream(uri)?.use(::orientation) ?: exifTransform(1)
        var bitmap = transformed(decoded, MAX_SIDE.toFloat() / max(decoded.width, decoded.height), transform)
        // JPEG has no alpha: transparent screenshots/PNGs would turn black.
        if (bitmap.hasAlpha()) {
            val opaque = createBitmap(bitmap.width, bitmap.height)
            Canvas(opaque).apply {
                drawColor(Color.WHITE)
                drawBitmap(bitmap, 0f, 0f, null)
            }
            bitmap = opaque
        }
        val thumbScale = THUMB_SIDE.toFloat() / max(bitmap.width, bitmap.height)
        val thumb = if (thumbScale < 1f) {
            bitmap.scale(
                max(1, (bitmap.width * thumbScale).roundToInt()),
                max(1, (bitmap.height * thumbScale).roundToInt()),
            )
        } else {
            bitmap
        }
        return PreparedPhoto(jpeg = bitmap.toJpeg(JPEG_QUALITY), thumb = thumb.toJpeg(THUMB_QUALITY))
    }

    /**
     * JPEG bytes -> upright bitmap with at most [maxSide] px. Applies
     * the EXIF orientation: photos from other clients may carry only that tag.
     */
    fun decode(bytes: ByteArray, maxSide: Int): ImageBitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, sampled(bounds, maxSide)) ?: return null
        val transform = runCatching { orientation(ByteArrayInputStream(bytes)) }.getOrDefault(exifTransform(1))
        // Subsampling only halves: scale the rest of the way, so e.g. a 1600 px
        // photo shown as a thumbnail stays a 256 px bitmap in the cache.
        val scale = maxSide.toFloat() / max(decoded.width, decoded.height)
        return transformed(decoded, scale, transform).asImageBitmap()
    }

    private fun sampled(bounds: BitmapFactory.Options, maxSide: Int): BitmapFactory.Options {
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSide) sample *= 2
        return BitmapFactory.Options().apply { inSampleSize = sample }
    }

    private fun orientation(input: InputStream): ExifTransform =
        exifTransform(ExifInterface(input).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL))

    /** Scales down (only if [scale] < 1) and applies [transform]. */
    private fun transformed(bitmap: Bitmap, scale: Float, transform: ExifTransform): Bitmap {
        val matrix = Matrix().apply {
            if (scale < 1f) postScale(scale, scale)
            if (transform.mirror) postScale(-1f, 1f)
            if (transform.rotation != 0) postRotate(transform.rotation.toFloat())
        }
        if (matrix.isIdentity) return bitmap
        // createBitmap moves the transformed image back to the origin.
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    }

    private fun Bitmap.toJpeg(quality: Int): ByteArray = ByteArrayOutputStream().use { out ->
        compress(Bitmap.CompressFormat.JPEG, quality, out)
        out.toByteArray()
    }
}

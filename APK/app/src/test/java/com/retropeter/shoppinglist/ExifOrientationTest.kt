package com.retropeter.shoppinglist

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ExifOrientationTest {
    @Test
    fun normalAndUnknownNeedNothing() {
        for (tag in listOf(0, 1, 9, -1)) {
            assertEquals(ExifTransform(rotation = 0, mirror = false), exifTransform(tag))
            assertTrue(exifTransform(tag).isIdentity)
        }
    }

    @Test
    fun rotations() {
        assertEquals(ExifTransform(rotation = 180, mirror = false), exifTransform(3))
        assertEquals(ExifTransform(rotation = 90, mirror = false), exifTransform(6))
        assertEquals(ExifTransform(rotation = 270, mirror = false), exifTransform(8))
    }

    @Test
    fun mirroredOrientations() {
        // Mirror horizontally first, then rotate clockwise.
        assertEquals(ExifTransform(rotation = 0, mirror = true), exifTransform(2))
        assertEquals(ExifTransform(rotation = 180, mirror = true), exifTransform(4))
        assertEquals(ExifTransform(rotation = 270, mirror = true), exifTransform(5))
        assertEquals(ExifTransform(rotation = 90, mirror = true), exifTransform(7))
    }

    /** Applies the transform to pixel (x, y) of a w x h image, as Matrix + createBitmap do. */
    private fun apply(t: ExifTransform, x: Int, y: Int, w: Int, h: Int): Pair<Int, Int> {
        var px = if (t.mirror) w - 1 - x else x
        var py = y
        var cw = w
        var ch = h
        repeat(t.rotation / 90) {
            // 90° clockwise: (x, y) -> (h - 1 - y, x)
            val nx = ch - 1 - py
            py = px
            px = nx
            val tmp = cw
            cw = ch
            ch = tmp
        }
        return px to py
    }

    /**
     * EXIF definition: where the stored pixel (0, 0) ends up when displayed
     * upright (TIFF 6.0, tag 0x0112), checked on a 4 x 3 image.
     */
    @Test
    fun storedOriginLandsWhereExifSays() {
        val w = 4
        val h = 3
        val expected = mapOf(
            1 to (0 to 0),
            2 to (w - 1 to 0),
            3 to (w - 1 to h - 1),
            4 to (0 to h - 1),
            5 to (0 to 0),
            6 to (h - 1 to 0),
            7 to (h - 1 to w - 1),
            8 to (0 to w - 1),
        )
        for ((tag, origin) in expected) {
            assertEquals("orientation $tag", origin, apply(exifTransform(tag), 0, 0, w, h))
        }
    }
}

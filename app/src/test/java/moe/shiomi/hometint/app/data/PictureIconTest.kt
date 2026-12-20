// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PictureIconTest {
    private val size = 20

    /** A gradient background (a small step a pixel) with a yellow square subject in the middle. */
    private fun picture(subject: Boolean = true) = IntArray(size * size) { i ->
        val x = i % size
        val y = i / size
        if (subject && x in 6..13 && y in 6..13) 0xFFFFEB3B.toInt()
        else (0xFF shl 24) or ((200 - 5 * x) shl 16) or (40 shl 8) or (100 + 4 * y)
    }

    @Test
    fun gradientBackgroundGoesSubjectStays() {
        val px = picture()
        assertTrue(PictureIcon.removeBackground(px, size, size))
        assertEquals(0, px[0])
        assertEquals(0, px[size * size - 1])
        assertEquals(0xFFFFEB3B.toInt(), px[10 * size + 10])
    }

    @Test
    fun allBackgroundIsKept() {
        val px = picture(subject = false)
        val before = px.copyOf()
        assertFalse(PictureIcon.removeBackground(px, size, size))
        assertTrue(before.contentEquals(px))
    }

    @Test
    fun transparentEdgesStopIt() {
        // A plate on transparency (an app icon's picture): nothing opaque touches the edge, nothing goes.
        val px = IntArray(size * size) { i ->
            val x = i % size
            val y = i / size
            if (x in 2..17 && y in 2..17) 0xFF3F51B5.toInt() else 0
        }
        val before = px.copyOf()
        assertFalse(PictureIcon.removeBackground(px, size, size))
        assertTrue(before.contentEquals(px))
    }

    @Test
    fun oneGradientIsOneTone() {
        // The gradient background and the yellow subject: two tones, the background the glyph's, the subject the plate's.
        val px = picture()
        PictureIcon.tones(px)
        assertEquals(255, px[0] ushr 24)
        assertEquals(255, px[size * size - 1] ushr 24)
        assertEquals(0, px[10 * size + 10] ushr 24)
        assertTrue(px.all { it and 0xFFFFFF == 0xFFFFFF })
    }

    @Test
    fun threeTonesStayApart() {
        // A black outline round a yellow subject on a purple background: ink, plate and the half tone between.
        val px = IntArray(size * size) { i ->
            val x = i % size
            val y = i / size
            when {
                x in 7..12 && y in 7..12 -> 0xFFFFEB3B.toInt()
                x in 5..14 && y in 5..14 -> 0xFF000000.toInt()
                else -> 0xFF8E3A9C.toInt()
            }
        }
        PictureIcon.tones(px)
        assertEquals(255, px[5 * size + 5] ushr 24)
        assertEquals(0, px[10 * size + 10] ushr 24)
        assertEquals(128f, (px[0] ushr 24).toFloat(), 1f)
    }

    @Test
    fun plainPictureKeepsItsLightness() {
        val black = IntArray(16) { 0xFF000000.toInt() }
        PictureIcon.tones(black)
        assertTrue(black.all { it ushr 24 == 255 })
        val white = IntArray(16) { -1 }
        PictureIcon.tones(white)
        assertTrue(white.all { it ushr 24 == 0 })
    }
}

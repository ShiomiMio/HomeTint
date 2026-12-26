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
    fun allBackgroundBetweenTransparentBarsIsKept() {
        // (A picture that isn't square, in the crop page's square.)
        val px = picture(subject = false).also { p -> for (i in p.indices) if (i / size !in 3..16) p[i] = 0 }
        val before = px.copyOf()
        assertFalse(PictureIcon.removeBackground(px, size, size))
        assertTrue(before.contentEquals(px))
    }

    @Test
    fun aRoundSubjectWithASmoothedEdgeStays() {
        // A disc on white, its edge smoothed as drawing programs do, at the sizes the crop page cuts at.
        for (side in listOf(384, 1024)) for (body in listOf(0xD32F2F, 0x1976D2, 0x388E3C, 0xFFEB3B, 0x000000)) {
            val c = side / 2.0
            val r = side * 0.4
            val px = IntArray(side * side) { i ->
                val d = Math.hypot(i % side + 0.5 - c, i / side + 0.5 - c)
                val cover = (r - d + 0.5).coerceIn(0.0, 1.0)
                fun channel(shift: Int) = Math.round((body shr shift and 0xFF) * cover + 255 * (1 - cover)).toInt() shl shift
                (0xFF shl 24) or channel(16) or channel(8) or channel(0)
            }
            assertTrue(PictureIcon.removeBackground(px, side, side))
            val name = "%06x at %d".format(java.util.Locale.ROOT, body, side)
            assertEquals(name, 0, px[0])
            // Whole up to its edge, and nothing of the background outside it.
            for (i in px.indices) {
                val d = Math.hypot(i % side + 0.5 - c, i / side + 0.5 - c)
                if (d < r - 2) assertEquals(name, (0xFF shl 24) or body, px[i])
                if (d > r + 2) assertEquals(name, 0, px[i])
            }
        }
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

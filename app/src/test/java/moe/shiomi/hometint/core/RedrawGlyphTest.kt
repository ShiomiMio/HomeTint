// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.image.BufferedImage
import java.awt.image.IndexColorModel
import java.io.File
import javax.imageio.ImageIO

/**
 * A system redraw is a glyph as it is only when it has transparent parts: ColorOS also downloads grey copies of the
 * whole icon (Kindle's monochrome.png: an opaque greyscale PNG), which came out as a solid dark icon and are now
 * turned into a glyph.
 */
class RedrawGlyphTest {
    private fun png(image: BufferedImage): File =
        File.createTempFile("redraw", ".png").apply { deleteOnExit(); ImageIO.write(image, "png", this) }

    @Test
    fun glyphWithAlphaIsUsed() {
        val img = BufferedImage(24, 24, BufferedImage.TYPE_INT_ARGB)
        img.setRGB(12, 12, 0xFF000000.toInt())
        assertTrue(Resolver.pngHasTransparency(png(img)))
    }

    @Test
    fun opaqueGreyPictureIsNot() {
        assertFalse(Resolver.pngHasTransparency(png(BufferedImage(24, 24, BufferedImage.TYPE_BYTE_GRAY))))
        assertFalse(Resolver.pngHasTransparency(png(BufferedImage(24, 24, BufferedImage.TYPE_INT_RGB))))
    }

    @Test
    fun paletteNeedsATransparentEntry() {
        val grey = ByteArray(2) { (it * 255).toByte() }
        val opaque = IndexColorModel(1, 2, grey, grey, grey)
        val clear = IndexColorModel(1, 2, grey, grey, grey, 0)
        assertFalse(Resolver.pngHasTransparency(png(BufferedImage(24, 24, BufferedImage.TYPE_BYTE_BINARY, opaque))))
        assertTrue(Resolver.pngHasTransparency(png(BufferedImage(24, 24, BufferedImage.TYPE_BYTE_BINARY, clear))))
    }

    @Test
    fun otherFilesAreLeftToTheDecoder() {
        val f = File.createTempFile("redraw", ".webp").apply { deleteOnExit(); writeBytes(byteArrayOf(1, 2, 3)) }
        assertTrue(Resolver.pngHasTransparency(f))
    }

    /** A dark figure on a lighter sky (Kindle's picture): the figure, the smaller tone, becomes the glyph. */
    @Test
    fun opaquePictureKeepsTheSmallerTone() {
        val side = 20
        val px = IntArray(side * side) { i ->
            val x = i % side
            val y = i / side
            val figure = x in 7..12 && y in 6..17
            val grey = if (figure) 10 else 120 + y * 4
            (0xFF shl 24) or (grey shl 16) or (grey shl 8) or grey
        }
        val alpha = MonoGenerator.pictureAlpha(px)
        assertTrue(alpha[10 * side + 9] > 240)
        assertTrue(alpha[2 * side + 2] < 15)
        assertTrue(alpha[18 * side + 18] < 15)
    }

    /** A light figure on a dark plate: the light tone becomes the glyph. */
    @Test
    fun lightFigureOnDarkPlate() {
        val px = IntArray(100) { i -> if (i % 10 in 4..5) 0xFFF0F0F0.toInt() else 0xFF202020.toInt() }
        val alpha = MonoGenerator.pictureAlpha(px)
        assertTrue(alpha[4] > 240)
        assertTrue(alpha[0] < 15)
    }

    /** A rounded picture: its transparent black corners are neither tone, and stay transparent. */
    @Test
    fun transparentCornersStayOut() {
        val side = 20
        val px = IntArray(side * side) { i ->
            val x = i % side
            val y = i / side
            val corner = (x < 3 || x > 16) && (y < 3 || y > 16)
            when {
                corner -> 0
                x in 8..11 -> 0xFFF0F0F0.toInt()
                else -> 0xFF606060.toInt()
            }
        }
        val alpha = MonoGenerator.pictureAlpha(px)
        assertTrue(alpha[10 * side + 9] > 240)
        assertTrue(alpha[10 * side + 2] < 15)
        assertTrue(alpha[0] == 0)
        assertTrue(alpha[19 * side + 19] == 0)
    }
}

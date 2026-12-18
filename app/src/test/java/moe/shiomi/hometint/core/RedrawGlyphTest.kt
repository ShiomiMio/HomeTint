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
 * A system redraw is used as a glyph only when it has transparent parts: ColorOS also downloads grey copies of the
 * whole icon (Kindle's monochrome.png: an opaque greyscale PNG), which came out as a solid dark icon.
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
}

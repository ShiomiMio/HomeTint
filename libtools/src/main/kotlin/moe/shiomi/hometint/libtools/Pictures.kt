// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.libtools

import java.awt.RenderingHints
import java.awt.color.ColorSpace
import java.awt.color.ICC_ColorSpace
import java.awt.color.ICC_Profile
import java.awt.image.BufferedImage
import java.awt.image.ColorConvertOp
import java.awt.image.DataBuffer
import java.awt.image.DataBufferByte
import java.awt.image.Raster
import java.io.ByteArrayInputStream
import java.util.zip.Inflater
import java.security.MessageDigest
import javax.imageio.ImageIO
import moe.shiomi.hometint.format.ImageHeader
import moe.shiomi.hometint.format.LibraryZip

/** Pictures as pixels (PNG only: the JDK reads no WebP), and the sizes HomeTint keeps them at. */
object Pictures {
    /** HomeTint keeps Monet icons at most this large (docs/LIBRARY_FORMAT.md §3)… */
    const val MONO_MAX = 432
    /** …and colour icons at most this large, square. */
    const val COLOR_MAX = 512

    /** Unpremultiplied ARGB, row by row. */
    class Pixels(val width: Int, val height: Int, val argb: IntArray, val bitDepth16: Boolean = false) {
        val square get() = width == height
        /** Transparency as HomeTint judges a Monet icon by ([LibraryZip.hasTransparency]: a shape, else a picture). */
        fun hasTransparency() = LibraryZip.hasTransparency(width, height) { x, y -> argb[y * width + x] ushr 24 }
    }

    fun isPng(b: ByteArray) = b.size >= 8 && (b[0].toInt() and 0xff) == 0x89 && b[1] == 'P'.code.toByte() && b[2] == 'N'.code.toByte() && b[3] == 'G'.code.toByte()

    fun isWebp(b: ByteArray) = b.size >= 12 && String(b, 0, 4, Charsets.ISO_8859_1) == "RIFF" && String(b, 8, 4, Charsets.ISO_8859_1) == "WEBP"

    /** Whether [b]'s header gives a size a library takes (read before decoding: a small file may declare a vast picture). */
    fun fits(b: ByteArray): Boolean = ImageHeader.size(b)
        ?.let { (w, h) -> w in 1..LibraryZip.MAX_IMAGE_SIDE && h in 1..LibraryZip.MAX_IMAGE_SIDE } == true

    /** [b] decoded, when it is a PNG the JDK can read of a size a library takes; null otherwise. */
    fun decode(b: ByteArray): Pixels? {
        if (!isPng(b) || !fits(b)) return null
        val img = try {
            ImageIO.read(ByteArrayInputStream(b))
        } catch (e: Exception) {
            null
        } ?: return null
        val w = img.width
        val h = img.height
        return Pixels(w, h, img.getRGB(0, 0, w, h, null, 0, w), img.colorModel.componentSize.any { it > 8 })
    }

    /** Largest ICC profile read from a PNG (Display P3's is under 1 KB; a bad file may claim far more). */
    private const val MAX_PROFILE = 1 shl 20

    /**
     * The RGB ICC profile PNG [b] says its colours in (its iCCP chunk; a theme's pictures are Display P3), else null.
     * The JDK reads such a PNG's values as if they were sRGB's: [inSrgb] converts them.
     */
    fun iccProfile(b: ByteArray): ICC_Profile? {
        if (!isPng(b)) return null
        var i = 8
        while (i + 12 <= b.size) {
            val length = ((b[i].toInt() and 0xff) shl 24) or ((b[i + 1].toInt() and 0xff) shl 16) or
                ((b[i + 2].toInt() and 0xff) shl 8) or (b[i + 3].toInt() and 0xff)
            if (length < 0 || length > b.size - i - 12) return null
            when (String(b, i + 4, 4, Charsets.ISO_8859_1)) {
                "iCCP" -> {
                    // A name of 1–79 bytes, a zero, compression method 0 (zlib), the compressed profile.
                    val start = i + 8
                    var nul = start
                    while (nul < start + length && b[nul] != 0.toByte()) nul++
                    if (nul - start !in 1..79 || nul + 2 > start + length || b[nul + 1] != 0.toByte()) return null
                    val raw = inflate(b, nul + 2, start + length - nul - 2) ?: return null
                    return runCatching { ICC_Profile.getInstance(raw) }.getOrNull()
                        ?.takeIf { it.colorSpaceType == ColorSpace.TYPE_RGB && it.numComponents == 3 }
                }
                // (Colour chunks come before the pixels.)
                "IDAT" -> return null
            }
            i += 12 + length
        }
        return null
    }

    private fun inflate(b: ByteArray, offset: Int, length: Int): ByteArray? {
        val inflater = Inflater()
        try {
            inflater.setInput(b, offset, length)
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(8192)
            while (!inflater.finished()) {
                val n = inflater.inflate(buf)
                if (n == 0 && (inflater.needsInput() || inflater.needsDictionary())) return null
                out.write(buf, 0, n)
                if (out.size() > MAX_PROFILE) return null
            }
            return out.toByteArray()
        } catch (e: java.util.zip.DataFormatException) {
            return null
        } finally {
            inflater.end()
        }
    }

    /**
     * [p], decoded from PNG [b], with its colours in sRGB, as Android draws such a picture: unchanged when [b] has no
     * RGB ICC profile. (Alpha as it was; fully transparent pixels as they were.)
     */
    fun inSrgb(b: ByteArray, p: Pixels): Pixels {
        val profile = iccProfile(b) ?: return p
        val n = p.argb.size
        val src = Raster.createInterleavedRaster(DataBuffer.TYPE_BYTE, p.width, p.height, 3, null)
        val s = (src.dataBuffer as DataBufferByte).data
        for (k in 0 until n) {
            val c = p.argb[k]
            s[3 * k] = (c ushr 16).toByte()
            s[3 * k + 1] = (c ushr 8).toByte()
            s[3 * k + 2] = c.toByte()
        }
        val dst = Raster.createInterleavedRaster(DataBuffer.TYPE_BYTE, p.width, p.height, 3, null)
        runCatching { ColorConvertOp(ICC_ColorSpace(profile), ColorSpace.getInstance(ColorSpace.CS_sRGB), null).filter(src, dst) }
            .onFailure { return p }
        val d = (dst.dataBuffer as DataBufferByte).data
        return Pixels(p.width, p.height, IntArray(n) { k ->
            val c = p.argb[k]
            if (c ushr 24 == 0) c
            else (c and 0xff000000.toInt()) or ((d[3 * k].toInt() and 0xff) shl 16) or ((d[3 * k + 1].toInt() and 0xff) shl 8) or (d[3 * k + 2].toInt() and 0xff)
        }, p.bitDepth16)
    }

    /** PNG [b] as a picture to draw with, its colours in sRGB ([inSrgb]); null when [decode] can't read it. */
    fun image(b: ByteArray): BufferedImage? {
        val p = decode(b)?.let { inSrgb(b, it) } ?: return null
        return BufferedImage(p.width, p.height, BufferedImage.TYPE_INT_ARGB).apply { setRGB(0, 0, p.width, p.height, p.argb, 0, p.width) }
    }

    /** [p] with every visible pixel white (a Monet icon's shape is its alpha: the colours in it are never drawn). */
    fun shapeOnly(p: Pixels): Pixels = Pixels(p.width, p.height, IntArray(p.argb.size) { i ->
        val a = p.argb[i] ushr 24
        if (a == 0) 0 else (a shl 24) or 0xffffff
    })

    /**
     * [p] drawn into a [side] × [side] square, scaled to fit and centred (on transparency when it isn't square), with
     * smooth downscaling (halving steps, then bicubic, on premultiplied pixels so edges don't darken).
     */
    fun fit(p: Pixels, side: Int): Pixels {
        var img = BufferedImage(p.width, p.height, BufferedImage.TYPE_INT_ARGB).apply { setRGB(0, 0, p.width, p.height, p.argb, 0, p.width) }
        val k = side / maxOf(p.width, p.height).toDouble()
        val tw = maxOf(1, Math.round(p.width * k).toInt())
        val th = maxOf(1, Math.round(p.height * k).toInt())
        // Halving steps while more than twice too large: bicubic alone would skip pixels.
        while (img.width / 2 >= tw && img.height / 2 >= th) img = scaled(img, img.width / 2, img.height / 2)
        if (img.width != tw || img.height != th) img = scaled(img, tw, th)
        val out = BufferedImage(side, side, BufferedImage.TYPE_INT_ARGB_PRE)
        val g = out.createGraphics()
        g.drawImage(img, (side - tw) / 2, (side - th) / 2, null)
        g.dispose()
        return Pixels(side, side, out.getRGB(0, 0, side, side, null, 0, side))
    }

    private fun scaled(src: BufferedImage, w: Int, h: Int): BufferedImage {
        val out = BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB_PRE)
        val g = out.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)
        g.setRenderingHint(RenderingHints.KEY_ALPHA_INTERPOLATION, RenderingHints.VALUE_ALPHA_INTERPOLATION_QUALITY)
        g.drawImage(src, 0, 0, w, h, null)
        g.dispose()
        return out
    }

    fun sha256(b: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }
}

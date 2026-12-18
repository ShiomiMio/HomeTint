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
        val argb = img.getRGB(0, 0, w, h, null, 0, w)
        // (A grey PNG's values are sRGB's, as Android reads them; the JDK takes them for linear grey and brightens them
        // on the way to RGB: the grey is read from the samples, the alpha kept.)
        if (img.colorModel.colorSpace.type == java.awt.color.ColorSpace.TYPE_GRAY) {
            val r = img.raster
            val bits = img.colorModel.componentSize[0]
            for (y in 0 until h) for (x in 0 until w) {
                val v = r.getSample(x, y, 0).let { if (bits > 8) it shr (bits - 8) else if (bits < 8) it * 255 / ((1 shl bits) - 1) else it }
                val i = y * w + x
                argb[i] = (argb[i] and 0xff000000.toInt()) or (v * 0x010101)
            }
        }
        return Pixels(w, h, argb, img.colorModel.componentSize.any { it > 8 })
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
     * [p] (decoded from PNG [b], or drawn from it at another size) with its colours in sRGB, as Android draws such a
     * picture: by its RGB ICC profile, else by its primaries (cHRM, with gAMA's curve, else sRGB's); unchanged when it
     * has neither or an sRGB chunk. (Alpha as it was; fully transparent pixels as they were.)
     */
    fun inSrgb(b: ByteArray, p: Pixels): Pixels {
        val convert = converter(b) ?: return p
        val out = p.argb.copyOf()
        // (A band of rows at a time: a large picture needs no second copy of itself.)
        var y = 0
        while (y < p.height) {
            val rows = minOf(BAND, p.height - y)
            if (!convert(out, y * p.width, p.width, rows)) return p
            y += rows
        }
        return Pixels(p.width, p.height, out, p.bitDepth16)
    }

    private const val BAND = 64

    /** What turns [b]'s colours into sRGB's: argb, from, width, rows (in place, alpha kept); false when it can't. */
    private fun converter(b: ByteArray): ((IntArray, Int, Int, Int) -> Boolean)? {
        iccProfile(b)?.let { profile ->
            val op = runCatching { ColorConvertOp(ICC_ColorSpace(profile), ColorSpace.getInstance(ColorSpace.CS_sRGB), null) }.getOrNull()
                ?: return null
            return { argb, from, width, rows ->
                val src = Raster.createInterleavedRaster(DataBuffer.TYPE_BYTE, width, rows, 3, null)
                val s = (src.dataBuffer as DataBufferByte).data
                for (k in 0 until width * rows) {
                    val c = argb[from + k]
                    s[3 * k] = (c ushr 16).toByte()
                    s[3 * k + 1] = (c ushr 8).toByte()
                    s[3 * k + 2] = c.toByte()
                }
                val dst = Raster.createInterleavedRaster(DataBuffer.TYPE_BYTE, width, rows, 3, null)
                runCatching { op.filter(src, dst) }.isSuccess.also { ok ->
                    if (ok) {
                        val d = (dst.dataBuffer as DataBufferByte).data
                        for (k in 0 until width * rows) {
                            val c = argb[from + k]
                            if (c ushr 24 == 0) continue
                            argb[from + k] = (c and 0xff000000.toInt()) or ((d[3 * k].toInt() and 0xff) shl 16) or
                                ((d[3 * k + 1].toInt() and 0xff) shl 8) or (d[3 * k + 2].toInt() and 0xff)
                        }
                    }
                }
            }
        }
        val (m, gamma) = primaries(b) ?: return null
        val decode = DoubleArray(256) { v -> val x = v / 255.0; if (gamma != null) Math.pow(x, 1 / gamma) else srgbToLinear(x) }
        return { argb, from, width, rows ->
            for (k in from until from + width * rows) {
                val c = argb[k]
                if (c ushr 24 == 0) continue
                val r = decode[(c ushr 16) and 0xff]
                val g = decode[(c ushr 8) and 0xff]
                val bl = decode[c and 0xff]
                fun out(i: Int) = (linearToSrgb((m[i] * r + m[i + 1] * g + m[i + 2] * bl).coerceIn(0.0, 1.0)) * 255 + 0.5).toInt()
                argb[k] = (c and 0xff000000.toInt()) or (out(0) shl 16) or (out(3) shl 8) or out(6)
            }
            true
        }
    }

    private fun srgbToLinear(x: Double) = if (x <= 0.04045) x / 12.92 else Math.pow((x + 0.055) / 1.055, 2.4)
    private fun linearToSrgb(x: Double) = if (x <= 0.0031308) x * 12.92 else 1.055 * Math.pow(x, 1 / 2.4) - 0.055

    /**
     * [b]'s primaries (cHRM, before its pixels, with no sRGB or ICC chunk) as the matrix from its linear RGB to sRGB's
     * (white adapted to D65, Bradford), with its gAMA (the exponent its values were encoded with; null: sRGB's curve).
     */
    internal fun primaries(b: ByteArray): Pair<DoubleArray, Double?>? {
        if (!isPng(b)) return null
        var chrm: DoubleArray? = null
        var gamma: Double? = null
        var i = 8
        fun int(at: Int) = ((b[at].toInt() and 0xff) shl 24) or ((b[at + 1].toInt() and 0xff) shl 16) or
            ((b[at + 2].toInt() and 0xff) shl 8) or (b[at + 3].toInt() and 0xff)
        while (i + 12 <= b.size) {
            val length = int(i)
            if (length < 0 || length > b.size - i - 12) return null
            when (String(b, i + 4, 4, Charsets.ISO_8859_1)) {
                "sRGB", "iCCP" -> return null
                "cHRM" -> if (length == 32) chrm = DoubleArray(8) { int(i + 8 + 4 * it) / 100000.0 }
                "gAMA" -> if (length == 4) gamma = int(i + 8) / 100000.0
                "IDAT" -> break
            }
            i += 12 + length
        }
        val c = chrm ?: return null
        val g = gamma?.takeIf { it > 0.01 && it < 10 }
        if (gamma != null && g == null) return null
        fun xyz(x: Double, y: Double) = if (y <= 0) null else doubleArrayOf(x / y, 1.0, (1 - x - y) / y)
        val w = xyz(c[0], c[1]) ?: return null
        val r = xyz(c[2], c[3]) ?: return null
        val gr = xyz(c[4], c[5]) ?: return null
        val bl = xyz(c[6], c[7]) ?: return null
        // Columns r, g, b scaled so that their sum is the white.
        val p = doubleArrayOf(r[0], gr[0], bl[0], r[1], gr[1], bl[1], r[2], gr[2], bl[2])
        val s = mul(inverse(p) ?: return null, w)
        val toXyz = DoubleArray(9) { p[it] * s[it % 3] }
        val bradford = doubleArrayOf(0.8951, 0.2664, -0.1614, -0.7502, 1.7135, 0.0367, 0.0389, -0.0685, 1.0296)
        val d65 = doubleArrayOf(0.95047, 1.0, 1.08883)
        val from = mul(bradford, w)
        val to = mul(bradford, d65)
        val scale = doubleArrayOf(to[0] / from[0], 0.0, 0.0, 0.0, to[1] / from[1], 0.0, 0.0, 0.0, to[2] / from[2])
        val adapt = mul(mul(inverse(bradford)!!, scale), bradford)
        val xyzToSrgb = doubleArrayOf(3.2404542, -1.5371385, -0.4985314, -0.9692660, 1.8760108, 0.0415560, 0.0556434, -0.2040259, 1.0572252)
        return mul(mul(xyzToSrgb, adapt), toXyz) to g
    }

    private fun mul(a: DoubleArray, b: DoubleArray): DoubleArray =
        if (b.size == 3) DoubleArray(3) { i -> a[3 * i] * b[0] + a[3 * i + 1] * b[1] + a[3 * i + 2] * b[2] }
        else DoubleArray(9) { k -> val i = k / 3; val j = k % 3; a[3 * i] * b[j] + a[3 * i + 1] * b[3 + j] + a[3 * i + 2] * b[6 + j] }

    private fun inverse(m: DoubleArray): DoubleArray? {
        val det = m[0] * (m[4] * m[8] - m[5] * m[7]) - m[1] * (m[3] * m[8] - m[5] * m[6]) + m[2] * (m[3] * m[7] - m[4] * m[6])
        if (Math.abs(det) < 1e-12) return null
        return doubleArrayOf(
            (m[4] * m[8] - m[5] * m[7]) / det, (m[2] * m[7] - m[1] * m[8]) / det, (m[1] * m[5] - m[2] * m[4]) / det,
            (m[5] * m[6] - m[3] * m[8]) / det, (m[0] * m[8] - m[2] * m[6]) / det, (m[2] * m[3] - m[0] * m[5]) / det,
            (m[3] * m[7] - m[4] * m[6]) / det, (m[1] * m[6] - m[0] * m[7]) / det, (m[0] * m[4] - m[1] * m[3]) / det,
        )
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

// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.format

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.CRC32
import java.util.zip.Inflater
import javax.imageio.ImageIO
import kotlin.random.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * PngCompress: every picture comes back pixel for pixel (read by a decoder of its own here, and accepted by the JDK's),
 * in the smallest colour type that holds it.
 */
class PngCompressTest {
    private class Decoded(val width: Int, val height: Int, val colorType: Int, val depth: Int, val argb: IntArray, val chunks: List<String>)

    /** A plain PNG reader (non-interlaced, depths 1–8): chunk CRCs checked, rows unfiltered, colours looked up. */
    private fun decode(png: ByteArray): Decoded {
        assertArrayEquals(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A), png.copyOf(8))
        fun int(at: Int) = (png[at].toInt() and 0xFF shl 24) or (png[at + 1].toInt() and 0xFF shl 16) or
            (png[at + 2].toInt() and 0xFF shl 8) or (png[at + 3].toInt() and 0xFF)
        var p = 8
        var w = 0; var h = 0; var depth = 0; var type = 0
        var plte = ByteArray(0); var trns = ByteArray(0)
        val idat = ByteArrayOutputStream()
        val chunks = ArrayList<String>()
        while (p < png.size) {
            val len = int(p)
            val name = String(png, p + 4, 4, Charsets.US_ASCII)
            val crc = CRC32().apply { update(png, p + 4, 4 + len) }
            assertEquals(name, crc.value.toInt(), int(p + 8 + len))
            val data = png.copyOfRange(p + 8, p + 8 + len)
            chunks += name
            when (name) {
                "IHDR" -> {
                    w = int(p + 8); h = int(p + 12); depth = data[8].toInt(); type = data[9].toInt()
                    assertEquals(0, data[12].toInt())
                }
                "PLTE" -> plte = data
                "tRNS" -> trns = data
                "IDAT" -> idat.write(data)
            }
            p += 12 + len
        }
        val inf = Inflater().apply { setInput(idat.toByteArray()) }
        val raw = ByteArrayOutputStream()
        val buf = ByteArray(65536)
        while (!inf.finished()) raw.write(buf, 0, inf.inflate(buf))
        val bytes = raw.toByteArray()
        val channels = when (type) { 0 -> 1; 2 -> 3; 3 -> 1; 4 -> 2; else -> 4 }
        val bpp = maxOf(1, channels * depth / 8)
        val stride = (w * channels * depth + 7) / 8
        assertEquals(h * (stride + 1), bytes.size)
        var prev = ByteArray(stride)
        val out = IntArray(w * h)
        for (y in 0 until h) {
            val f = bytes[y * (stride + 1)].toInt()
            val cur = bytes.copyOfRange(y * (stride + 1) + 1, (y + 1) * (stride + 1))
            for (i in 0 until stride) {
                val a = if (i >= bpp) cur[i - bpp].toInt() and 0xFF else 0
                val b = prev[i].toInt() and 0xFF
                val c = if (i >= bpp) prev[i - bpp].toInt() and 0xFF else 0
                val pr = when (f) {
                    0 -> 0; 1 -> a; 2 -> b; 3 -> (a + b) / 2
                    4 -> { val q = a + b - c; val pa = Math.abs(q - a); val pb = Math.abs(q - b); val pc = Math.abs(q - c); if (pa <= pb && pa <= pc) a else if (pb <= pc) b else c }
                    else -> error("filter $f")
                }
                cur[i] = (cur[i] + pr).toByte()
            }
            for (x in 0 until w) {
                fun u(i: Int) = cur[i].toInt() and 0xFF
                out[y * w + x] = when (type) {
                    0 -> { val g = u(x); (0xFF shl 24) or (g shl 16) or (g shl 8) or g }
                    4 -> { val g = u(2 * x); (u(2 * x + 1) shl 24) or (g shl 16) or (g shl 8) or g }
                    2 -> (0xFF shl 24) or (u(3 * x) shl 16) or (u(3 * x + 1) shl 8) or u(3 * x + 2)
                    6 -> (u(4 * x + 3) shl 24) or (u(4 * x) shl 16) or (u(4 * x + 1) shl 8) or u(4 * x + 2)
                    else -> {
                        val bit = x * depth
                        val i = (u(bit ushr 3) shr (8 - depth - (bit and 7))) and ((1 shl depth) - 1)
                        val alpha = if (i < trns.size) trns[i].toInt() and 0xFF else 0xFF
                        (alpha shl 24) or (plte[3 * i].toInt() and 0xFF shl 16) or (plte[3 * i + 1].toInt() and 0xFF shl 8) or (plte[3 * i + 2].toInt() and 0xFF)
                    }
                }
            }
            prev = cur
        }
        return Decoded(w, h, type, depth, out, chunks)
    }

    /** Encodes, reads back with both decoders, and checks every pixel (a fully transparent one: its alpha only). */
    private fun roundTrip(w: Int, h: Int, argb: IntArray, thorough: Boolean = false): Decoded {
        val png = PngCompress.encode(w, h, argb, thorough)
        val d = decode(png)
        assertEquals(w, d.width)
        assertEquals(h, d.height)
        for (i in argb.indices) {
            if (argb[i] ushr 24 == 0) assertEquals("pixel $i", 0, d.argb[i] ushr 24)
            else assertEquals("pixel $i", argb[i], d.argb[i])
        }
        val img = ImageIO.read(ByteArrayInputStream(png))
        assertNotNull("the JDK reads it", img)
        assertEquals(w, img.width)
        assertEquals(listOf("IHDR"), d.chunks.take(1))
        assertTrue(d.chunks.toString(), d.chunks.all { it in setOf("IHDR", "PLTE", "tRNS", "IDAT", "IEND") })
        return d
    }

    private val r = Random(42)

    @Test
    fun everyColourTypeComesBackExactly() {
        // RGBA, many colours.
        assertEquals(6, roundTrip(37, 23, IntArray(37 * 23) { r.nextInt() or 0x01000000 }).colorType)
        // Opaque RGB.
        assertEquals(2, roundTrip(31, 17, IntArray(31 * 17) { r.nextInt() or (0xFF shl 24) }).colorType)
        // Opaque grey with more than 256 pixels of 256 levels: grey or a palette, whichever is smaller; both exact.
        roundTrip(64, 64, IntArray(64 * 64) { val g = (it * 7) and 0xFF; (0xFF shl 24) or (g shl 16) or (g shl 8) or g })
        // Grey with alpha, more than 256 combinations: grey + alpha.
        assertEquals(4, roundTrip(40, 40, IntArray(1600) { val g = r.nextInt(256); val a = 1 + r.nextInt(255); (a shl 24) or (g shl 16) or (g shl 8) or g }).colorType)
    }

    @Test
    fun aMonetIconIsAPalette() {
        // White glyph with soft edges on transparency, as HomeTint's masks are.
        val w = 108
        val px = IntArray(w * w) { i ->
            val x = i % w - 54; val y = i / w - 54
            val d = Math.sqrt((x * x + y * y).toDouble())
            val a = ((40 - d) * 64).toInt().coerceIn(0, 255)
            (a shl 24) or 0xFFFFFF
        }
        val d = roundTrip(w, w, px)
        // (A palette or grey with alpha, whichever is smaller: never RGBA's four bytes a pixel.)
        assertTrue("type ${d.colorType}", d.colorType == 3 || d.colorType == 4)
    }

    @Test
    fun fewColoursPackIntoFewBits() {
        for ((colors, depth) in listOf(2 to 1, 3 to 2, 4 to 2, 9 to 4, 16 to 4, 17 to 8)) {
            // (Colourful: grey ones may be smaller as grey.)
            val pal = IntArray(colors) { java.awt.Color.HSBtoRGB(it / colors.toFloat(), 0.8f, 0.9f) or (0xFF shl 24) }
            // (An odd width: the last byte of each row is part full. Large enough for the palette to pay for itself.)
            val d = roundTrip(61, 47, IntArray(61 * 47) { pal[r.nextInt(colors)] })
            assertEquals("$colors colours", 3, d.colorType)
            assertEquals("$colors colours", depth, d.depth)
        }
    }

    @Test
    fun transparentPixelsAndEdgeSizes() {
        // Fully transparent pixels of any colour, and semi-transparent ones kept exactly.
        roundTrip(9, 9, IntArray(81) { if (it % 3 == 0) r.nextInt() and 0x00FFFFFF else r.nextInt() or 0x01000000 })
        roundTrip(1, 1, intArrayOf(0x80123456.toInt()))
        roundTrip(1, 50, IntArray(50) { r.nextInt() })
        roundTrip(50, 1, IntArray(50) { r.nextInt() }, thorough = true)
    }

    /**
     * Real icons (a folder of PNGs given as -Dpng.samples=<dir>): how much smaller, and how long it takes. Skipped
     * without it.
     */
    @Test
    fun samples() {
        val dir = System.getProperty("png.samples")?.let(::File)?.takeIf { it.isDirectory } ?: return
        var before = 0L
        var after = 0L
        var n = 0
        val t0 = System.nanoTime()
        for (f in dir.listFiles().orEmpty().filter { it.name.endsWith(".png") }.sortedBy { it.name }) {
            val img = ImageIO.read(f) ?: continue
            val argb = img.getRGB(0, 0, img.width, img.height, null, 0, img.width)
            val png = PngCompress.encode(img.width, img.height, argb, thorough = System.getProperty("png.thorough") == "true")
            assertArrayEquals(f.name, argb.map { if (it ushr 24 == 0) 0 else it }.toIntArray(), decode(png).argb.map { if (it ushr 24 == 0) 0 else it }.toIntArray())
            before += f.length()
            after += minOf(f.length(), png.size.toLong())
            n++
        }
        val ms = (System.nanoTime() - t0) / 1_000_000
        println("png samples: $n files, $before -> $after bytes (${after * 100 / maxOf(1, before)} %), $ms ms")
    }
    @Test
    fun aPictureThatSaysItsOwnColoursIsToldApart() {
        val plain = PngCompress.encode(2, 2, IntArray(4) { 0xff336699.toInt() })
        assertTrue(!PngCompress.hasColorProfile(plain))
        /** [plain] with a chunk [type] of [data] put after its IHDR (as an encoder writing a profile does). */
        fun with(type: String, data: ByteArray): ByteArray {
            val body = type.toByteArray(Charsets.US_ASCII) + data
            val crc = CRC32().apply { update(body) }.value.toInt()
            fun int(v: Int) = byteArrayOf((v ushr 24).toByte(), (v ushr 16).toByte(), (v ushr 8).toByte(), v.toByte())
            val ihdrEnd = 8 + 12 + 13
            return plain.copyOf(ihdrEnd) + int(data.size) + body + int(crc) + plain.copyOfRange(ihdrEnd, plain.size)
        }
        assertTrue(PngCompress.hasColorProfile(with("iCCP", "Display P3".toByteArray() + byteArrayOf(0, 0, 1, 2, 3))))
        assertTrue(PngCompress.hasColorProfile(with("cHRM", ByteArray(32))))
        // (sRGB and gamma say the colours are sRGB's, which is what a picture without them is read as anyway.)
        assertTrue(!PngCompress.hasColorProfile(with("sRGB", byteArrayOf(0))))
        // (Primaries beside an sRGB chunk, as ImageMagick writes for sRGB pictures: none of their own.)
        assertTrue(!PngCompress.hasColorProfile(with("sRGB", byteArrayOf(0)).let { s ->
            val ihdrEnd = 8 + 12 + 13
            s.copyOf(ihdrEnd) + with("cHRM", ByteArray(32)).copyOfRange(ihdrEnd, ihdrEnd + 12 + 32) + s.copyOfRange(ihdrEnd, s.size)
        }))
        // A chunk length past the end (or one that would overflow) ends the search.
        val bad = plain.copyOf().also { b -> val at = 8 + 12 + 13; b[at] = 0x7f; b[at + 1] = 0xff.toByte(); b[at + 2] = 0xff.toByte(); b[at + 3] = 0xf8.toByte() }
        assertTrue(!PngCompress.hasColorProfile(bad))
        assertTrue(!PngCompress.hasColorProfile(ByteArray(0)))
        assertTrue(!PngCompress.hasColorProfile(byteArrayOf(1, 2, 3)))
        // A profile chunk whose length runs past the end: a broken file, no profile.
        val cut = with("iCCP", "P3".toByteArray() + byteArrayOf(0, 0) + ByteArray(40)).let { it.copyOf(8 + 12 + 13 + 20) }
        assertTrue(!PngCompress.hasColorProfile(cut))
    }

    /** A picture kept as it is keeps its pixels and how their colours are meant, and nothing else of its file. */
    @Test
    fun strippedKeepsPixelsAndColoursOnly() {
        val plain = PngCompress.encode(2, 2, IntArray(4) { 0xff336699.toInt() })
        fun with(b: ByteArray, type: String, data: ByteArray): ByteArray {
            val body = type.toByteArray(Charsets.US_ASCII) + data
            val crc = CRC32().apply { update(body) }.value.toInt()
            fun int(v: Int) = byteArrayOf((v ushr 24).toByte(), (v ushr 16).toByte(), (v ushr 8).toByte(), v.toByte())
            val ihdrEnd = 8 + 12 + 13
            return b.copyOf(ihdrEnd) + int(data.size) + body + int(crc) + b.copyOfRange(ihdrEnd, b.size)
        }
        val coloured = with(with(plain, "cHRM", ByteArray(32)), "iCCP", "P3".toByteArray() + byteArrayOf(0, 0, 1, 2))
        assertArrayEquals(coloured, PngCompress.stripped(coloured))
        val meta = with(with(with(coloured, "tEXt", "Author\u0000x".toByteArray()), "eXIf", ByteArray(10)), "tIME", ByteArray(7))
        assertArrayEquals(coloured, PngCompress.stripped(meta))
        // What follows its end is left out; a broken file is none.
        assertArrayEquals(coloured, PngCompress.stripped(meta + byteArrayOf(1, 2, 3)))
        assertNull(PngCompress.stripped(meta.copyOf(meta.size - 5)))
        assertNull(PngCompress.stripped(byteArrayOf(1, 2, 3)))
        assertEquals(decode(plain).argb.toList(), decode(PngCompress.stripped(plain)!!).argb.toList())
    }

    @Test
    fun knowsWhatItWrote() {
        val pictures = listOf(
            IntArray(64 * 64) { 0xff000000.toInt() or it * 4099 },                         // RGB
            IntArray(64 * 64) { (it and 0xff shl 24) or (it * 4099 and 0xffffff) }, // RGBA
            IntArray(64 * 64) { (it * 7 and 0xff shl 24) or 0xffffff },                      // a Monet icon's
            IntArray(64 * 64) { if (it % 3 == 0) 0 else 0xff336699.toInt() },                // a palette
        )
        for (px in pictures) {
            val png = PngCompress.encode(64, 64, px)
            assertTrue(PngCompress.isPacked(png))
            assertTrue(PngCompress.isPlain(png))
            // (Cut, or followed by something: to be written again.)
            assertTrue(!PngCompress.isPacked(png.copyOf(png.size - 1)))
            assertTrue(!PngCompress.isPacked(png + 0))
        }
        // The same pixels as Java writes them (a lower level): not packed.
        val few = IntArray(64 * 64) { if (it % 3 == 0) 0x80112233.toInt() else 0xff336699.toInt() }
        val image = java.awt.image.BufferedImage(64, 64, java.awt.image.BufferedImage.TYPE_INT_ARGB)
        image.setRGB(0, 0, 64, 64, few, 0, 64)
        val other = java.io.ByteArrayOutputStream().also { javax.imageio.ImageIO.write(image, "png", it) }.toByteArray()
        assertTrue(!PngCompress.isPacked(other))
    }
}

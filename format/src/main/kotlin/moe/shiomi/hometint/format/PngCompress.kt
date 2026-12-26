// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.format

import java.io.ByteArrayOutputStream
import java.util.zip.CRC32
import java.util.zip.Deflater

/**
 * PNG as small as this encoder can make it, without changing how a pixel looks: for icon libraries that are shared and
 * uploaded.
 *
 * Every pixel stays exactly as given (lossless), except that fully transparent pixels all become one (their colour
 * can't show; Android keeps them as 0 anyway). What it chooses, keeping the smallest result:
 * - the colour type: a palette (with transparency, in 1, 2, 4 or 8 bits a pixel) where there are at most 256 colours,
 *   else grey, grey with alpha, RGB or RGBA, whichever holds the pixels; a Monet icon (white with alpha) becomes one
 *   byte a pixel instead of RGBA's four;
 * - the row filters and zlib strategy: none with the default one, or per row the filter with the smallest sum of bytes
 *   with the "filtered" one (what won on HomeTint's icons; [encode]'s thorough mode tries every pairing), at zlib's best
 *   level.
 * Nothing else goes in: no gamma, colour profile, text or time (IHDR, PLTE, tRNS, one IDAT, IEND).
 */
object PngCompress {
    /** Largest side accepted (icons are at most 512 px; this keeps a bad call from allocating gigabytes). */
    const val MAX_SIDE = 4096

    /**
     * Whether PNG [png] says its own colours (an ICC profile, or primaries without an sRGB chunk: a theme's pictures
     * are Display P3): written again here, without them, its colours would be read as sRGB (or, decoded on Android,
     * made sRGB's), so such a picture is kept as it is unless it must change.
     */
    fun hasColorProfile(png: ByteArray): Boolean {
        if (png.size < 8 || png[0] != 0x89.toByte() || png[1] != 'P'.code.toByte()) return false
        var i = 8
        var primaries = false
        while (i + 8 <= png.size) {
            val length = intAt(png, i)
            // (A chunk past the end: a broken file, whatever it says.)
            if (length < 0 || length > png.size - i - 12) return false
            when (String(png, i + 4, 4, Charsets.ISO_8859_1)) {
                "iCCP" -> return true
                // (Primaries with an sRGB chunk are sRGB's, as ImageMagick writes them: a picture as any other.)
                "sRGB" -> return false
                "cHRM" -> primaries = true
                // (Colour chunks come before the pixels.)
                "IDAT" -> return primaries
            }
            i += 12 + length
        }
        return primaries
    }

    /** What a picture kept as it is keeps of its file ([stripped]): its pixels and how their colours are meant. */
    private val KEPT = setOf("IHDR", "PLTE", "tRNS", "IDAT", "IEND", "iCCP", "cHRM", "gAMA", "sRGB", "sBIT", "cICP", "mDCV", "cLLI")

    /**
     * PNG [png] without what isn't its pixels or their colours (text, time, Exif and so on: a picture kept as it is
     * carries no one's metadata out); null when it isn't a whole PNG.
     */
    fun stripped(png: ByteArray): ByteArray? {
        if (png.size < 8 || !png.copyOf(8).contentEquals(SIGNATURE)) return null
        val out = java.io.ByteArrayOutputStream(png.size)
        out.write(png, 0, 8)
        var i = 8
        while (i + 8 <= png.size) {
            val length = intAt(png, i)
            if (length < 0 || length > png.size - i - 12) return null
            val type = String(png, i + 4, 4, Charsets.ISO_8859_1)
            if (type in KEPT) out.write(png, i, 12 + length)
            i += 12 + length
            // (Nothing after the end: what follows it is no picture.)
            if (type == "IEND") return out.toByteArray()
        }
        return null
    }

    /**
     * Whether PNG [png], whose pixels are [argb], is already as [encode] writes one: nothing in it but its pixels, in the
     * colour type encode would choose, at zlib's best level. Writing such a picture again takes most of an export's time
     * and gives the same size (a library that was made with HomeTint's tools: every picture of it).
     */
    fun isPacked(png: ByteArray, argb: IntArray): Boolean =
        plainLevel(png) == 3 && hasBestType(png[24].toInt(), png[25].toInt(), argb)

    /**
     * Whether PNG [png] is a whole file with nothing in it but its pixels, of 8 bits a channel at most (what [encode]
     * writes): one that can be kept as it is where a picture of our own is wanted.
     */
    fun isPlain(png: ByteArray): Boolean = plainLevel(png) >= 0 && png[24] <= 8

    /** How hard the writer of plain PNG [png] tried (zlib's 0 to 3); -1 when it has other chunks, or isn't whole. */
    private fun plainLevel(png: ByteArray): Int {
        if (png.size < 26 || !png.copyOf(8).contentEquals(SIGNATURE)) return -1
        var i = 8
        var level = -1
        while (i + 8 <= png.size) {
            val length = intAt(png, i)
            if (length < 0 || length > png.size - i - 12) return -1
            when (String(png, i + 4, 4, Charsets.ISO_8859_1)) {
                "IHDR", "PLTE", "tRNS" -> Unit
                // (The two top bits of a zlib stream's second byte: how hard its writer tried, 3 the most.)
                "IDAT" -> if (level < 0 && length >= 2) level = (png[i + 9].toInt() and 0xFF) ushr 6
                "IEND" -> return if (i + 12 == png.size) level else -1
                else -> return -1
            }
            i += 12 + length
        }
        return -1
    }

    /**
     * Whether [depth] and colour [type] are the smallest that hold [argb]: a palette's, or that of [truecolor]. (Of 256
     * colours or fewer without a palette, only trying says which is smaller: no.)
     */
    private fun hasBestType(depth: Int, type: Int, argb: IntArray): Boolean {
        if (type == 3) return true
        if (depth != 8) return false
        val colors = HashSet<Int>()
        var opaque = true
        var gray = true
        for (p in argb) {
            if (p ushr 24 != 0xFF) opaque = false
            if (p ushr 24 == 0) {
                if (colors.size <= 256) colors += 0
                continue
            }
            val r = p shr 16 and 0xFF
            if (r != (p shr 8 and 0xFF) || r != (p and 0xFF)) gray = false
            if (colors.size <= 256) colors += p
            // (Nothing smaller than RGBA holds it any more.)
            if (!opaque && !gray && colors.size > 256) return type == 6
        }
        return colors.size > 256 && type == truecolorType(opaque, gray)
    }

    private fun truecolorType(opaque: Boolean, gray: Boolean): Int = if (gray) (if (opaque) 0 else 4) else if (opaque) 2 else 6

    private fun intAt(b: ByteArray, i: Int) = ((b[i].toInt() and 0xff) shl 24) or ((b[i + 1].toInt() and 0xff) shl 16) or
        ((b[i + 2].toInt() and 0xff) shl 8) or (b[i + 3].toInt() and 0xff)

    /**
     * The smallest PNG this encoder makes of [argb] ([width] × [height], row by row, 0xAARRGGBB, not premultiplied).
     * [thorough] also tries every filter on every candidate (slower; for few pictures).
     */
    fun encode(width: Int, height: Int, argb: IntArray, thorough: Boolean = false): ByteArray {
        require(width in 1..MAX_SIDE && height in 1..MAX_SIDE && argb.size == width * height) { "size ${width}x$height" }
        var opaque = true
        var gray = true
        for (p in argb) {
            if (p ushr 24 != 0xFF) opaque = false
            val r = p shr 16 and 0xFF
            if (r != (p shr 8 and 0xFF) || r != (p and 0xFF)) gray = false
            if (!opaque && !gray) break
        }
        // Fully transparent pixels all read the same: one palette entry, and runs of equal bytes.
        val px = IntArray(argb.size) { if (argb[it] ushr 24 == 0) 0 else argb[it] }
        val candidates = ArrayList<Raw>(2)
        palette(width, height, px)?.let { candidates += it }
        candidates += truecolor(width, height, px, opaque, gray)
        return candidates.asSequence().map { raw -> assemble(width, height, raw, compress(raw, thorough)) }.minBy { it.size }
    }

    /** Unfiltered rows of one colour type: [rows] each [stride] bytes, [bpp] bytes a pixel (at least 1) for filters. */
    private class Raw(
        val colorType: Int, val depth: Int, val rows: Array<ByteArray>, val bpp: Int,
        val plte: ByteArray? = null, val trns: ByteArray? = null,
    )

    private fun palette(width: Int, height: Int, px: IntArray): Raw? {
        val counts = HashMap<Int, Int>()
        for (p in px) {
            counts[p] = (counts[p] ?: 0) + 1
            if (counts.size > 256) return null
        }
        // Transparent entries first (tRNS then stops at the last of them), in order of alpha, then of colour: similar
        // indices for similar pixels.
        val colors = counts.keys.sortedWith(compareBy<Int>({ it ushr 24 }, { it and 0xFFFFFF }))
        val index = HashMap<Int, Int>(colors.size * 2)
        colors.forEachIndexed { i, c -> index[c] = i }
        val depth = when {
            colors.size <= 2 -> 1
            colors.size <= 4 -> 2
            colors.size <= 16 -> 4
            else -> 8
        }
        val stride = (width * depth + 7) / 8
        val rows = Array(height) { y ->
            val row = ByteArray(stride)
            for (x in 0 until width) {
                val i = index.getValue(px[y * width + x])
                val bit = x * depth
                val shift = 8 - depth - (bit and 7)
                row[bit ushr 3] = (row[bit ushr 3].toInt() or (i shl shift)).toByte()
            }
            row
        }
        val plte = ByteArray(colors.size * 3)
        colors.forEachIndexed { i, c ->
            plte[i * 3] = (c shr 16).toByte()
            plte[i * 3 + 1] = (c shr 8).toByte()
            plte[i * 3 + 2] = c.toByte()
        }
        val transparent = colors.count { it ushr 24 != 0xFF }
        val trns = if (transparent == 0) null else ByteArray(transparent) { (colors[it] ushr 24).toByte() }
        return Raw(3, depth, rows, 1, plte, trns)
    }

    private fun truecolor(width: Int, height: Int, px: IntArray, opaque: Boolean, gray: Boolean): Raw {
        val type = truecolorType(opaque, gray)
        val bpp = when (type) {
            0 -> 1
            4 -> 2
            2 -> 3
            else -> 4
        }
        val rows = Array(height) { y ->
            val row = ByteArray(width * bpp)
            var o = 0
            for (x in 0 until width) {
                val p = px[y * width + x]
                when (type) {
                    0 -> row[o++] = p.toByte()
                    4 -> {
                        row[o++] = p.toByte()
                        row[o++] = (p ushr 24).toByte()
                    }
                    2 -> {
                        row[o++] = (p shr 16).toByte()
                        row[o++] = (p shr 8).toByte()
                        row[o++] = p.toByte()
                    }
                    else -> {
                        row[o++] = (p shr 16).toByte()
                        row[o++] = (p shr 8).toByte()
                        row[o++] = p.toByte()
                        row[o++] = (p ushr 24).toByte()
                    }
                }
            }
            row
        }
        return Raw(type, 8, rows, bpp)
    }

    /** The smallest zlib stream of [raw]'s rows over the filter choices and strategies tried. */
    private fun compress(raw: Raw, thorough: Boolean): ByteArray {
        // Measured on HomeTint's own icons (400 masks, colour icons): unfiltered with zlib's default strategy, or
        // filtered row by row with its "filtered" strategy, was always the smallest; the other filters and pairings
        // never were. Thorough tries them all.
        val tries = if (thorough) {
            (-1..4).flatMap { f -> listOf(f to Deflater.DEFAULT_STRATEGY, f to Deflater.FILTERED) }
        } else listOf(0 to Deflater.DEFAULT_STRATEGY, -1 to Deflater.FILTERED)
        return tries.asSequence().map { (filter, strategy) -> deflate(filtered(raw, filter), strategy) }.minBy { it.size }
    }

    /** [raw]'s rows, each after its filter type byte: [filter] 0–4 for every row, or -1 to choose per row. */
    private fun filtered(raw: Raw, filter: Int): ByteArray {
        val stride = raw.rows[0].size
        val out = ByteArray(raw.rows.size * (stride + 1))
        val zero = ByteArray(stride)
        val trial = Array(5) { ByteArray(stride) }
        var o = 0
        for (y in raw.rows.indices) {
            val cur = raw.rows[y]
            val prev = if (y == 0) zero else raw.rows[y - 1]
            val type = if (filter >= 0) {
                apply(filter, cur, prev, raw.bpp, trial[filter])
                filter
            } else {
                // The filter whose output sums smallest (bytes read as signed): libpng's heuristic.
                var bestType = 0
                var bestSum = Long.MAX_VALUE
                for (t in 0..4) {
                    apply(t, cur, prev, raw.bpp, trial[t])
                    var sum = 0L
                    for (b in trial[t]) sum += kotlin.math.abs(b.toInt())
                    if (sum < bestSum) {
                        bestSum = sum
                        bestType = t
                    }
                }
                bestType
            }
            out[o++] = type.toByte()
            System.arraycopy(trial[type], 0, out, o, stride)
            o += stride
        }
        return out
    }

    private fun apply(type: Int, cur: ByteArray, prev: ByteArray, bpp: Int, out: ByteArray) {
        for (i in cur.indices) {
            val x = cur[i].toInt() and 0xFF
            val a = if (i >= bpp) cur[i - bpp].toInt() and 0xFF else 0
            val b = prev[i].toInt() and 0xFF
            val c = if (i >= bpp) prev[i - bpp].toInt() and 0xFF else 0
            out[i] = when (type) {
                0 -> x
                1 -> x - a
                2 -> x - b
                3 -> x - ((a + b) ushr 1)
                else -> x - paeth(a, b, c)
            }.toByte()
        }
    }

    private fun paeth(a: Int, b: Int, c: Int): Int {
        val p = a + b - c
        val pa = kotlin.math.abs(p - a)
        val pb = kotlin.math.abs(p - b)
        val pc = kotlin.math.abs(p - c)
        return if (pa <= pb && pa <= pc) a else if (pb <= pc) b else c
    }

    private fun deflate(data: ByteArray, strategy: Int): ByteArray {
        val d = Deflater(Deflater.BEST_COMPRESSION)
        try {
            d.setStrategy(strategy)
            d.setInput(data)
            d.finish()
            val out = ByteArrayOutputStream(data.size / 4 + 64)
            val buf = ByteArray(64 * 1024)
            while (!d.finished()) out.write(buf, 0, d.deflate(buf))
            return out.toByteArray()
        } finally {
            d.end()
        }
    }

    private val SIGNATURE = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)

    private fun assemble(width: Int, height: Int, raw: Raw, idat: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(idat.size + 128)
        out.write(SIGNATURE)
        val ihdr = ByteArray(13)
        int(ihdr, 0, width)
        int(ihdr, 4, height)
        ihdr[8] = raw.depth.toByte()
        ihdr[9] = raw.colorType.toByte()
        // (Compression 0, filter method 0, no interlace.)
        chunk(out, "IHDR", ihdr)
        raw.plte?.let { chunk(out, "PLTE", it) }
        raw.trns?.let { chunk(out, "tRNS", it) }
        chunk(out, "IDAT", idat)
        chunk(out, "IEND", ByteArray(0))
        return out.toByteArray()
    }

    private fun chunk(out: ByteArrayOutputStream, type: String, data: ByteArray) {
        val head = ByteArray(8)
        int(head, 0, data.size)
        for (i in 0 until 4) head[4 + i] = type[i].code.toByte()
        out.write(head)
        out.write(data)
        val crc = CRC32()
        crc.update(head, 4, 4)
        crc.update(data)
        val tail = ByteArray(4)
        int(tail, 0, crc.value.toInt())
        out.write(tail)
    }

    private fun int(b: ByteArray, at: Int, v: Int) {
        b[at] = (v ushr 24).toByte()
        b[at + 1] = (v ushr 16).toByte()
        b[at + 2] = (v ushr 8).toByte()
        b[at + 3] = v.toByte()
    }
}

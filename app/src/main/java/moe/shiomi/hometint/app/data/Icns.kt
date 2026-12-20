// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

/**
 * The largest picture in a macOS icon file (.icns): a PNG one as it is (ic07–ic14, icp4–icp6 and others), or the old
 * RGB ones (is32, il32, ih32, it32 with their s8mk… masks; ARGB in ic04/ic05) as pixels. JPEG 2000 pictures, which
 * Android can't decode, are skipped.
 */
internal object Icns {
    sealed interface Picture {
        val side: Int
    }

    class Png(val bytes: ByteArray, override val side: Int) : Picture

    /** [side] × [side] ARGB pixels. */
    class Pixels(val px: IntArray, override val side: Int) : Picture

    fun looksLike(bytes: ByteArray): Boolean = bytes.size >= HEADER && tag(bytes, 0) == "icns"

    /** The largest picture in [bytes] (a PNG one when it is as large as an RGB one), or null if there is none. */
    fun largest(bytes: ByteArray): Picture? {
        if (!looksLike(bytes)) return null
        val end = minOf(bytes.size.toLong(), int(bytes, 4).toLong() and 0xFFFFFFFFL).toInt()
        val entries = HashMap<String, ByteArray>()
        var at = HEADER
        while (at + HEADER <= end) {
            val type = tag(bytes, at)
            val len = int(bytes, at + 4)
            if (len < HEADER || at.toLong() + len > end) break
            entries[type] = bytes.copyOfRange(at + HEADER, at + len)
            at += len
        }
        var best: Picture? = null
        fun offer(p: Picture?) {
            val b = best
            if (p == null) return
            if (b == null || p.side > b.side || (p.side == b.side && p is Png && b !is Png)) best = p
        }
        for ((type, data) in entries) {
            when {
                isPng(data) -> pngSide(data)?.let { offer(Png(data, it)) }
                data.size >= 4 && tag(data, 0) == "ARGB" -> ARGB_SIDES[type]?.let { offer(argb(data, it)) }
            }
        }
        for ((type, side, mask) in RGB) {
            val data = entries[type] ?: continue
            if (isPng(data)) continue
            offer(rgb(data, side, entries[mask], skip = if (type == "it32") 4 else 0))
        }
        return best
    }

    private const val HEADER = 8

    /** The old RGB pictures: type, side, mask type. */
    private val RGB = listOf(Triple("is32", 16, "s8mk"), Triple("il32", 32, "l8mk"), Triple("ih32", 48, "h8mk"), Triple("it32", 128, "t8mk"))

    /** The ARGB pictures' sides by type. */
    private val ARGB_SIDES = mapOf("ic04" to 16, "ic05" to 32, "icp4" to 16, "icp5" to 32, "icp6" to 64)

    private val PNG_SIGNATURE = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)

    private fun isPng(d: ByteArray) = d.size >= 24 && (0 until 8).all { d[it] == PNG_SIGNATURE[it] }

    /** The PNG's longer side, from its header. */
    private fun pngSide(d: ByteArray): Int? {
        val w = int(d, 16)
        val h = int(d, 20)
        return if (w <= 0 || h <= 0) null else maxOf(w, h)
    }

    private fun tag(b: ByteArray, at: Int) = String(b, at, 4, Charsets.ISO_8859_1)

    private fun int(b: ByteArray, at: Int): Int =
        (b[at].toInt() and 0xFF shl 24) or (b[at + 1].toInt() and 0xFF shl 16) or (b[at + 2].toInt() and 0xFF shl 8) or (b[at + 3].toInt() and 0xFF)

    private fun rgb(data: ByteArray, side: Int, mask: ByteArray?, skip: Int): Pixels? {
        val n = side * side
        // Uncompressed when exactly the size of three planes (some writers), else run-length coded.
        val planes = if (data.size - skip == 3 * n) data.copyOfRange(skip, skip + 3 * n) else unpack(data, skip, 3 * n) ?: return null
        val alpha = mask?.takeIf { it.size >= n }
        return Pixels(IntArray(n) { i ->
            val a = alpha?.get(i)?.toInt()?.and(0xFF) ?: 0xFF
            (a shl 24) or (planes[i].toInt() and 0xFF shl 16) or (planes[n + i].toInt() and 0xFF shl 8) or (planes[2 * n + i].toInt() and 0xFF)
        }, side)
    }

    private fun argb(data: ByteArray, side: Int): Pixels? {
        val n = side * side
        val planes = unpack(data, 4, 4 * n) ?: return null
        return Pixels(IntArray(n) { i ->
            (planes[i].toInt() and 0xFF shl 24) or (planes[n + i].toInt() and 0xFF shl 16) or
                (planes[2 * n + i].toInt() and 0xFF shl 8) or (planes[3 * n + i].toInt() and 0xFF)
        }, side)
    }

    /**
     * [count] bytes run-length decoded from [data] at [from]: a byte below 0x80 is followed by that many plus one bytes
     * as they are, a larger one by a byte repeated that many minus 125 times. Null when the data runs out first.
     */
    internal fun unpack(data: ByteArray, from: Int, count: Int): ByteArray? {
        val out = ByteArray(count)
        var o = 0
        var i = from
        while (o < count) {
            if (i >= data.size) return null
            val c = data[i++].toInt() and 0xFF
            if (c < 0x80) {
                val run = c + 1
                if (i + run > data.size || o + run > count) return null
                System.arraycopy(data, i, out, o, run)
                i += run
                o += run
            } else {
                val run = c - 125
                if (i >= data.size || o + run > count) return null
                out.fill(data[i++], o, o + run)
                o += run
            }
        }
        return out
    }
}

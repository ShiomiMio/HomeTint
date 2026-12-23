// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import java.nio.ByteBuffer
import java.util.zip.CRC32
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

/** vivo's mask and back plate as compiled nine-patches (see PackShape.ninePatch). */
class PackShapeTest {
    /** A PNG's chunks (type, data), checking each CRC. */
    private fun chunks(png: ByteArray): List<Pair<String, ByteArray>> {
        val b = ByteBuffer.wrap(png, 8, png.size - 8)
        val out = ArrayList<Pair<String, ByteArray>>()
        while (b.hasRemaining()) {
            val len = b.int
            val type = ByteArray(4).also { b.get(it) }
            val data = ByteArray(len).also { b.get(it) }
            val crc = CRC32().apply { update(type); update(data) }.value.toInt()
            assertEquals("CRC of ${String(type)}", crc, b.int)
            out += String(type, Charsets.US_ASCII) to data
        }
        return out
    }

    private fun chunk(type: String, data: ByteArray): ByteArray {
        val t = type.toByteArray(Charsets.US_ASCII)
        val crc = CRC32().apply { update(t); update(data) }.value.toInt()
        return ByteBuffer.allocate(12 + data.size).putInt(data.size).put(t).put(data).putInt(crc).array()
    }

    // (A 1 × 1 transparent PNG: signature, IHDR, IDAT, IEND.)
    private val png = byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10) +
        chunk("IHDR", ByteBuffer.allocate(13).putInt(1).putInt(1).put(8).put(6).put(0).put(0).put(0).array()) +
        chunk("IDAT", java.io.ByteArrayOutputStream().also { o -> java.util.zip.DeflaterOutputStream(o).use { it.write(ByteArray(5)) } }.toByteArray()) +
        chunk("IEND", ByteArray(0))

    @Test
    fun openIsOnlyForColourPacksAndCutsNothing() {
        assertEquals(PackShape.entries, PackShape.choices(colour = true))
        assertEquals(PackShape.entries - PackShape.OPEN, PackShape.choices(colour = false))
        assertEquals(PackShape.OPEN, PackShape.of("open"))
        // (No outline: no mask, no plate, and previews show the system's shape.)
        assertEquals(listOf(PackShape.SYSTEM, PackShape.OPEN), PackShape.entries.filter { it.pathData == null })
    }

    @Test
    fun chunkFollowsTheHeaderAndHasAaptsLayout() {
        val out = PackShape.ninePatch(png, 320, 320)
        assertArrayEquals(png.copyOfRange(0, 8), out.copyOfRange(0, 8))
        val c = chunks(out)
        assertEquals(listOf("IHDR", "npTc", "IDAT", "IEND"), c.map { it.first })
        val np = ByteBuffer.wrap(c[1].second)
        // (Res_png_9patch::serializedSize: 32 + 4 × (x divs + y divs + colours), which the reader requires.)
        assertEquals(32 + 4 * (2 + 2 + 9), np.capacity())
        assertEquals(listOf<Byte>(0, 2, 2, 9), (0 until 4).map { np.get(it) })
        np.position(32)
        assertEquals(listOf(0, 320, 0, 320), List(4) { np.int })
        assertEquals(List(9) { 1 }, List(9) { np.int })
    }
}

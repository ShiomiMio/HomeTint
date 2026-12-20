// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import java.io.ByteArrayOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IcnsTest {
    private fun entry(type: String, data: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(type.toByteArray(Charsets.ISO_8859_1))
        val len = data.size + 8
        out.write(byteArrayOf((len ushr 24).toByte(), (len ushr 16).toByte(), (len ushr 8).toByte(), len.toByte()))
        out.write(data)
        return out.toByteArray()
    }

    private fun icns(vararg entries: ByteArray): ByteArray {
        val body = entries.fold(ByteArray(0)) { a, b -> a + b }
        return entry("icns", body)
    }

    /** One 16 × 16 plane run-length coded: 256 bytes of [v] in runs of 130 and 126. */
    private fun plane(v: Int) = byteArrayOf(0xFF.toByte(), v.toByte(), 0xFB.toByte(), v.toByte())

    private fun png(side: Int): ByteArray {
        val b = ByteArray(33)
        byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A).copyInto(b)
        for ((at, v) in listOf(16 to side, 20 to side)) {
            b[at + 2] = (v ushr 8).toByte()
            b[at + 3] = v.toByte()
        }
        return b
    }

    @Test
    fun runLengthCoding() {
        // Three bytes as they are, then one repeated five times.
        assertArrayEquals(byteArrayOf(1, 2, 3, 9, 9, 9, 9, 9), Icns.unpack(byteArrayOf(2, 1, 2, 3, 0x82.toByte(), 9), 0, 8))
        assertNull(Icns.unpack(byteArrayOf(5, 1), 0, 6))
    }

    @Test
    fun oldRgbWithItsMask() {
        val rgb = plane(0x11) + plane(0x22) + plane(0x33)
        val p = Icns.largest(icns(entry("is32", rgb), entry("s8mk", ByteArray(256) { 0x80.toByte() })))
        assertTrue(p is Icns.Pixels)
        p as Icns.Pixels
        assertEquals(16, p.side)
        assertEquals(0x80112233.toInt(), p.px[0])
        assertEquals(0x80112233.toInt(), p.px[255])
    }

    @Test
    fun largestPngWins() {
        val big = png(512)
        val p = Icns.largest(icns(entry("is32", plane(1) + plane(2) + plane(3)), entry("ic07", png(128)), entry("ic09", big)))
        assertTrue(p is Icns.Png)
        assertEquals(512, p!!.side)
        assertArrayEquals(big, (p as Icns.Png).bytes)
    }

    @Test
    fun brokenFilesGiveNothing() {
        assertNull(Icns.largest("icns".toByteArray() + byteArrayOf(0, 0, 0, 8)))
        assertNull(Icns.largest(byteArrayOf(1, 2, 3)))
        // An entry longer than the file is not read.
        assertNull(Icns.largest(icns(byteArrayOf(0x69, 0x73, 0x33, 0x32, 0, 0, 0x10, 0))))
    }
}

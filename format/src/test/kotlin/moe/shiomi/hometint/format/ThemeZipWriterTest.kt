// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.format

import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.util.Calendar
import java.util.GregorianCalendar
import java.util.Random
import java.util.zip.CRC32
import java.util.zip.ZipFile
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The zip a theme is written as: whole local headers, entries larger than memory holds, names, dates. */
class ThemeZipWriterTest {
    private val dir: File = Files.createTempDirectory("zipw").toFile()

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    /**
     * Past [ThemeZipWriter.byteLimit] or [ThemeZipWriter.limit] an entry is not written, nor the folders it would have
     * brought; [ThemeZipWriter.size] is the zip's size as written.
     */
    @Test
    fun entriesPastTheLimitsAreLeftOut() {
        val piece = ByteArray(1000).also { Random(2).nextBytes(it) }
        val o = ByteArrayOutputStream()
        val sizes = ArrayList<Long>()
        ThemeZipWriter(o).use { z ->
            z.byteLimit = 3500
            assertTrue(z.put("a.png", piece, ThemeZipWriter.STORE))
            assertTrue(z.put("b.png", piece, ThemeZipWriter.STORE))
            // (Its folder would fit, the picture not: neither is written.)
            assertFalse(z.put("c/foreground.png", piece + piece, ThemeZipWriter.STORE))
            assertTrue(z.put("d.png", piece.copyOf(800), ThemeZipWriter.STORE))
            assertFalse(z.put("e.png", piece, ThemeZipWriter.STORE))
            z.limit = 4
            assertTrue(z.put("f", byteArrayOf(1)))
            assertFalse(z.put("g", byteArrayOf(1)))
            sizes += z.size
        }
        val bytes = o.toByteArray()
        assertEquals(sizes.single(), bytes.size.toLong())
        assertTrue(bytes.size <= 3500)
        ZipFile(File(dir, "l.zip").apply { writeBytes(bytes) }).use { z ->
            assertEquals(listOf("a.png", "b.png", "d.png", "f"), z.entries().asSequence().map { it.name }.toList())
        }
    }

    /** A group (a clock's dial and hands) is said to fit only when all of it does, as it would be written at most. */
    @Test
    fun aGroupFitsWhole() {
        val piece = ByteArray(1000).also { Random(3).nextBytes(it) }
        ThemeZipWriter(ByteArrayOutputStream()).use { z ->
            z.byteLimit = 3500
            assertTrue(z.fits(listOf("c/dial.png" to piece, "c/hour.png" to piece)))
            assertFalse(z.fits(listOf("c/dial.png" to piece, "c/hour.png" to piece, "c/minute.png" to piece, "c/second.png" to piece)))
            assertTrue(z.put("a.png", piece))
            assertFalse(z.fits(listOf("a.png" to byteArrayOf(1))))
            assertFalse(z.fits(listOf("x.png" to byteArrayOf(1), "x.png" to byteArrayOf(1))))
            z.limit = 3
            // (The folder counts: three entries more.)
            assertFalse(z.fits(listOf("d/one.png" to byteArrayOf(1), "d/two.png" to byteArrayOf(1))))
            assertTrue(z.fits(listOf("one.png" to byteArrayOf(1), "two.png" to byteArrayOf(1))))
        }
    }

    @Test
    fun entriesAreReadBackWithTheirHeaders() {
        val big = ByteArray(9 shl 20).also { Random(1).nextBytes(it) }
        val text = "表情 icon".repeat(1000).toByteArray()
        val time = GregorianCalendar(2026, 11, 12, 10, 34, 56).timeInMillis
        val bytes = ByteArrayOutputStream().also { o ->
            ThemeZipWriter(o, time).use { z ->
                assertTrue(z.folder("preview"))
                assertFalse(z.folder("preview/"))
                // (More than is compressed in memory: through a file.)
                assertTrue(z.put("preview/big.jpg", big, ThemeZipWriter.STORE))
                assertTrue(z.put("名前.xml", text))
                assertFalse(z.put("名前.xml", byteArrayOf(1)))
            }
        }.toByteArray()
        val f = File(dir, "t.zip").apply { writeBytes(bytes) }
        ZipFile(f).use { z ->
            assertEquals(listOf("preview/", "preview/big.jpg", "名前.xml"), z.entries().asSequence().map { it.name }.toList())
            assertArrayEquals(big, z.getInputStream(z.getEntry("preview/big.jpg")).readBytes())
            assertArrayEquals(text, z.getInputStream(z.getEntry("名前.xml")).readBytes())
            val e = z.getEntry("名前.xml")
            val c = GregorianCalendar().apply { timeInMillis = e.time }
            assertEquals(listOf(2026, 11, 12, 10, 34, 56), listOf(Calendar.YEAR, Calendar.MONTH, Calendar.DAY_OF_MONTH,
                Calendar.HOUR_OF_DAY, Calendar.MINUTE, Calendar.SECOND).map(c::get))
        }
        // Local headers: the CRC and sizes in them (no data descriptor), the UTF-8 flag only for a name that needs it.
        val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        var at = 0
        val seen = ArrayList<Triple<Int, Long, Long>>()
        while (b.getInt(at) == 0x04034b50) {
            val flags = b.getShort(at + 6).toInt() and 0xFFFF
            val crc = b.getInt(at + 14).toLong() and 0xFFFFFFFFL
            val csize = b.getInt(at + 18).toLong() and 0xFFFFFFFFL
            val nameLen = b.getShort(at + 26).toInt() and 0xFFFF
            seen += Triple(flags, crc, csize)
            at += 30 + nameLen + csize.toInt()
        }
        assertEquals(listOf(0, 0, 0x800), seen.map { it.first })
        assertEquals(CRC32().apply { update(big) }.value, seen[1].second)
        assertEquals(big.size.toLong(), seen[1].third)
        assertEquals(CRC32().apply { update(text) }.value, seen[2].second)
    }
}

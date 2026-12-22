// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import java.io.File
import java.util.concurrent.Executors
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpooledFilesTest {
    private val spool = File.createTempFile("spool", null)

    @Test
    fun keepsOrderAndReplaces() {
        SpooledFiles(spool).use { f ->
            f["b"] = byteArrayOf(1, 2, 3)
            f["a"] = ByteArray(0)
            f["c"] = byteArrayOf(9)
            f["b"] = byteArrayOf(4, 5)
            assertEquals(listOf("b", "a", "c"), f.keys.toList())
            assertEquals(3, f.size)
            assertArrayEquals(byteArrayOf(4, 5), f["b"])
            assertArrayEquals(ByteArray(0), f.getValue("a"))
            assertNull(f["d"])
            assertFalse("d" in f)
            assertEquals(listOf(2, 0, 1), f.map { (_, bytes) -> bytes.size })
        }
        assertFalse("the spool goes when it is closed", spool.exists())
    }

    @Test
    fun usedFromSeveralThreads() {
        SpooledFiles(spool).use { f ->
            for (i in 0 until 200) f["$i"] = ByteArray(i + 1) { i.toByte() }
            val pool = Executors.newFixedThreadPool(4)
            val jobs = f.keys.toList().map { k -> pool.submit { f[k] = f.getValue(k).copyOf(k.toInt() / 2 + 1) } }
            jobs.forEach { it.get() }
            pool.shutdown()
            assertEquals((0 until 200).map(Int::toString), f.keys.toList())
            assertTrue(f.all { (k, bytes) -> bytes.size == k.toInt() / 2 + 1 && bytes.all { it == k.toInt().toByte() } })
        }
    }
}

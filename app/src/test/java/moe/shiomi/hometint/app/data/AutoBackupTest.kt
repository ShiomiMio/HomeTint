// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

/** The automatic backup: at every moment of writing a new one, a whole backup is in the folder. */
class AutoBackupTest {
    /** A folder of documents in memory; [renames]: whether its documents can be renamed. */
    private class Folder(val renames: Boolean = true) : AutoBackup.Folder<Int> {
        val names = LinkedHashMap<Int, String>()
        val content = HashMap<Int, ByteArray>()
        private var next = 1

        fun byName() = names.entries.associate { (id, n) -> n to String(content[id] ?: ByteArray(0)) }

        override fun find(name: String) = names.entries.firstOrNull { it.value == name }?.key
        override fun create(name: String) = next++.also { names[it] = name; content[it] = ByteArray(0) }
        override fun write(doc: Int, content: (OutputStream) -> Unit) {
            val out = ByteArrayOutputStream()
            // (Truncated first, as "wt" does: a write that fails halfway leaves what it got to.)
            this.content[doc] = ByteArray(0)
            try {
                content(out)
            } finally {
                this.content[doc] = out.toByteArray()
            }
        }
        override fun read(doc: Int): InputStream = ByteArrayInputStream(content.getValue(doc))
        override fun canRename(doc: Int) = renames
        override fun rename(doc: Int, name: String): Int {
            check(renames)
            check(find(name) == null) { "$name is there" }
            names[doc] = name
            return doc
        }
        override fun delete(doc: Int) {
            names.remove(doc)
            content.remove(doc)
        }
    }

    private fun backup(text: String): (OutputStream) -> Unit = { it.write(text.toByteArray()) }

    @Test
    fun theOneItReplacesIsKeptAsThePreviousBackup() {
        val f = Folder()
        AutoBackup.replace(f, backup("one"))
        assertEquals(mapOf(AutoBackup.NAME to "one"), f.byName())
        AutoBackup.replace(f, backup("two"))
        assertEquals(mapOf(AutoBackup.NAME to "two", AutoBackup.PREVIOUS to "one"), f.byName())
        AutoBackup.replace(f, backup("three"))
        assertEquals(mapOf(AutoBackup.NAME to "three", AutoBackup.PREVIOUS to "two"), f.byName())
    }

    @Test
    fun aBackupThatTakesLongWaitsForMoreChanges() {
        assertEquals(5_000L, AutoBackup.delayAfter(0))
        assertEquals(40_000L, AutoBackup.delayAfter(40_000))
        assertEquals(120_000L, AutoBackup.delayAfter(600_000))
    }

    @Test
    fun aFailedWriteLeavesTheBackupAsItWas() {
        val f = Folder()
        AutoBackup.replace(f, backup("one"))
        assertThrows(IOException::class.java) {
            AutoBackup.replace(f) { out ->
                out.write("tw".toByteArray())
                throw IOException("disk full")
            }
        }
        assertEquals(mapOf(AutoBackup.NAME to "one"), f.byName())
    }

    @Test
    fun interruptedBetweenTheRenamesStillHasAWholeBackup() {
        // (Stopped after NAME became PREVIOUS: PREVIOUS and NEW are both whole; the next run puts a new one in place.)
        val f = Folder()
        f.content[f.create(AutoBackup.PREVIOUS)] = "one".toByteArray()
        f.content[f.create(AutoBackup.NEW)] = "two".toByteArray()
        AutoBackup.replace(f, backup("three"))
        assertEquals(mapOf(AutoBackup.PREVIOUS to "one", AutoBackup.NAME to "three"), f.byName())
    }

    @Test
    fun aFolderWithoutRenamesIsWrittenOverFromTheNewCopy() {
        val f = Folder(renames = false)
        AutoBackup.replace(f, backup("one"))
        AutoBackup.replace(f, backup("two"))
        assertEquals(mapOf(AutoBackup.NAME to "two"), f.byName())
        assertNull(f.find(AutoBackup.NEW))
    }
}

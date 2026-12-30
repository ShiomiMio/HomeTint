// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import moe.shiomi.hometint.app.TestContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

/**
 * The automatic backup: at every moment of writing a new one, a whole backup is in the folder, and one another
 * installation left there is never lost.
 */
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
        override fun modified(doc: Int) = MADE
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

    private fun Folder.put(name: String, text: String) {
        content[create(name)] = text.toByteArray()
    }

    private fun sum(text: String) = MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }

    @Test
    fun theOneItReplacesIsKeptAsThePreviousBackup() {
        val f = Folder()
        AutoBackup.replace(f, content = backup("one"))
        assertEquals(mapOf(AutoBackup.NAME to "one"), f.byName())
        AutoBackup.replace(f, content = backup("two"))
        assertEquals(mapOf(AutoBackup.NAME to "two", AutoBackup.PREVIOUS to "one"), f.byName())
        AutoBackup.replace(f, content = backup("three"))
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
        AutoBackup.replace(f, content = backup("one"))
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
        AutoBackup.replace(f, content = backup("three"))
        assertEquals(mapOf(AutoBackup.PREVIOUS to "one", AutoBackup.NAME to "three"), f.byName())
    }

    @Test
    fun aFolderWithoutRenamesIsWrittenOverFromTheNewCopy() {
        val f = Folder(renames = false)
        AutoBackup.replace(f, content = backup("one"))
        AutoBackup.replace(f, content = backup("two"))
        assertEquals(mapOf(AutoBackup.NAME to "two"), f.byName())
        assertNull(f.find(AutoBackup.NEW))
    }

    @Test
    fun anEarlierInstallationsBackupsAreKeptUnderDatedNames() {
        val f = Folder()
        f.put(AutoBackup.NAME, "old")
        f.put(AutoBackup.PREVIOUS, "older")
        val base = AutoBackup.settle(f, own = setOf(sum("mine")), both = false, empty = false)
        assertEquals(AutoBackup.BASE, base)
        listOf("one", "two", "three").forEach { AutoBackup.replace(f, base!!, backup(it)) }
        assertEquals(mapOf(DATED to "old", DATED_2 to "older", AutoBackup.NAME to "three", AutoBackup.PREVIOUS to "two"), f.byName())
    }

    @Test
    fun anEarlierInstallationsBackupIsCopiedWhereItCantBeRenamed() {
        val f = Folder(renames = false)
        f.put(AutoBackup.NAME, "old")
        val base = AutoBackup.settle(f, own = emptySet(), both = false, empty = false)
        AutoBackup.replace(f, base!!, backup("one"))
        assertEquals(mapOf(DATED to "old", AutoBackup.NAME to "one"), f.byName())
    }

    @Test
    fun ownBackupsStayWhereTheyAre() {
        // (Turned off and on again.)
        val f = Folder()
        f.put(AutoBackup.NAME, "two")
        f.put(AutoBackup.PREVIOUS, "one")
        val before = f.byName()
        assertEquals(AutoBackup.BASE, AutoBackup.settle(f, own = setOf(sum("two"), sum("one")), both = true, empty = true))
        assertEquals(before, f.byName())
        assertEquals(AutoBackup.BASE, AutoBackup.settle(Folder(), own = emptySet(), both = true, empty = true))
    }

    @Test
    fun nothingIsWrittenOverAnotherBackupWhileThereIsNothingToBackUp() {
        val f = Folder()
        f.put(AutoBackup.NAME, "old")
        assertNull(AutoBackup.settle(f, own = emptySet(), both = false, empty = true))
        assertEquals(mapOf(AutoBackup.NAME to "old"), f.byName())
    }

    @Test
    fun theOtherEditionsBackupsStayAndThisOnesGetANameOfTheirOwn() {
        val f = Folder()
        f.put(AutoBackup.NAME, "theirs")
        val base = AutoBackup.settle(f, own = emptySet(), both = true, empty = false)!!
        assertEquals(AutoBackup.EDITION_BASE, base)
        AutoBackup.replace(f, base, backup("one"))
        AutoBackup.replace(f, base, backup("two"))
        assertEquals(mapOf(AutoBackup.NAME to "theirs", "$base.zip" to "two", "$base.previous.zip" to "one"), f.byName())
        // (Turned off and on again: its own are found again.)
        assertEquals(base, AutoBackup.settle(f, own = setOf(sum("two"), sum("one")), both = true, empty = false))
        assertEquals(3, f.names.size)
    }

    @Test
    fun aBackupThatFailsIsToldOfOnce() {
        val ctx = TestContext()
        try {
            val prefs = ctx.getSharedPreferences("auto_backup", 0)
            // (Failing since before HomeTint told of it: told then as well.)
            prefs.edit().putString("tree", "content://a").putString("name", "Backups").putBoolean("failed", true).apply()
            fun told() = Failures.kept(ctx).filter { it.job == Failures.Job.BACKUP }.map { it.name to it.detail }
            AutoBackup.ended(ctx, "content://a", IOException("gone"))
            assertEquals(listOf("Backups" to "IOException: gone"), told())
            // Closed on the start page: the next tries, one at every start, don't bring it back.
            Failures.solved(ctx, Failures.Job.BACKUP, "")
            AutoBackup.ended(ctx, "content://a", IOException("gone"))
            assertEquals(emptyList<Any>(), told())
            assertEquals(true, prefs.getBoolean("failed", false))
            // One that went through takes the card with it, and a later failure is told anew.
            AutoBackup.ended(ctx, "content://a", null)
            assertEquals(false, prefs.getBoolean("failed", true))
            AutoBackup.ended(ctx, "content://a", IOException("gone again"))
            assertEquals(1, told().size)
            AutoBackup.ended(ctx, "content://a", null)
            assertEquals(emptyList<Any>(), told())
            // Another folder chosen while it was written: the old one's failure is nobody's concern.
            prefs.edit().putString("tree", "content://b").apply()
            AutoBackup.ended(ctx, "content://a", IOException("gone"))
            assertEquals(emptyList<Any>(), told())
            assertEquals(false, prefs.getBoolean("failed", true))
        } finally {
            ctx.delete()
        }
    }

    private companion object {
        /** When every document was last written. */
        const val MADE = 1_766_500_000_000L
        val DATED = AutoBackup.BASE + "-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(Date(MADE)) + ".zip"
        val DATED_2 = DATED.replace(".zip", "-2.zip")
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SystemIconsTest {
    private val a = "c" + "a".repeat(40)
    private val b = "c" + "b".repeat(40)

    @Test
    fun foldKeepsFirstRecordAndAppliesJournal() {
        val t = SystemIcons.fold(
            """
            cfg=1
            --manifest--
            bak|com.x.y|recbg.png
            new|com.x.y|recfg.png
            dir|com.x.z
            --journal--
            +new|com.x.y|recbg.png
            -|com.x.y|recfg.png
            +hid|com.x.y|mat.png
            -dir|com.x.z
            +dir|com.x.w
            """.trimIndent(),
        )
        assertEquals("bak", t.files["com.x.y|recbg.png"])
        assertFalse("com.x.y|recfg.png" in t.files)
        assertEquals("hid", t.files["com.x.y|mat.png"])
        assertEquals(setOf("com.x.w"), t.dirs)
    }

    @Test
    fun foldDropsInvalidNames() {
        val t = SystemIcons.fold("--manifest--\nnew|com.x.y|../../etc.png\nnew|bad name|recbg.png\nnew|com.x.y|x;rm.png\ndir|../x\n")
        assertTrue(t.files.isEmpty())
        assertTrue(t.dirs.isEmpty())
    }

    @Test
    fun scriptUndoesWhatIsNoLongerWanted() {
        val tracked = SystemIcons.fold("--manifest--\nnew|com.x.y|recbg.png\nbak|com.x.y|recfg.png\nhid|com.x.y|mat.png\ndir|com.x.y\n")
        val s = SystemIcons.script(tracked, emptyList()) { "/src/$it" }
        assertTrue("undo_new 'com.x.y' 'recbg.png'" in s)
        assertTrue("undo_bak 'com.x.y' 'recfg.png'" in s)
        assertTrue("undo_bak 'com.x.y' 'mat.png'" in s)
        assertTrue("undo_dir 'com.x.y'" in s)
        assertFalse("put '" in s)
    }

    @Test
    fun scriptKeepsKnownStates() {
        val tracked = SystemIcons.fold("--manifest--\nbak|com.x.y|recbg.png\n")
        val s = SystemIcons.script(tracked, listOf(SystemIcons.Slot("com.x.y", "", a))) { "/src/$it" }
        assertTrue("put 'com.x.y' 'recbg.png' '/src/$a/bg.png' 'bak'" in s)
        assertTrue("put 'com.x.y' 'recfg.png' '/src/$a/fg.png' ''" in s)
        assertTrue("hide 'com.x.y' 'mat.png'" in s)
        assertFalse("undo_" in s.substringAfter("HT_EOF\nmv"))
    }

    @Test
    fun nightIsTheDarkPictureWhenThereIsOne() {
        val s = SystemIcons.script(SystemIcons.fold(""), listOf(SystemIcons.Slot("com.x.y", "", a, b), SystemIcons.Slot("com.x.z", "", b))) { "/src/$it" }
        assertTrue("put 'com.x.y' 'rec_night.png' '/src/$a/night.png' ''" in s)
        assertTrue("put 'com.x.y' 'recfg.png' '/src/$a/fg.png' ''" in s)
        assertTrue("put 'com.x.z' 'rec_night.png' '/src/$b/fg.png' ''" in s)
    }

    /**
     * Writes the script for a device test: build/sysicons/in.txt holds a scenario name on its first line and the
     * output of the read step after it; the script goes to build/sysicons/out.sh. Skipped without the input.
     */
    @Test
    fun deviceScenario() {
        val dir = File("build/sysicons")
        val input = File(dir, "in.txt").takeIf { it.isFile } ?: return
        val lines = input.readText().replace("\r", "")
        val scenario = lines.substringBefore('\n')
        val state = lines.substringAfter('\n', "")
        val slots = when (scenario) {
            // Two apps, one with an activity of its own, and a package whose folder is a link.
            "one" -> listOf(
                SystemIcons.Slot("com.test.a", "", a),
                SystemIcons.Slot("com.test.a", "com.test.a.Second_", b),
                SystemIcons.Slot("com.test.b", "", b),
                SystemIcons.Slot("com.test.c", "", a),
            )
            // com.test.b no longer wanted, com.test.a's own icon changed.
            "two" -> listOf(SystemIcons.Slot("com.test.a", "", b))
            // Feature off.
            else -> emptyList()
        }
        File(dir, "out.sh").writeText(SystemIcons.script(SystemIcons.fold(state), slots) { "/data/local/tmp/ht_src/$it" })
    }
}

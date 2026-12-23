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
        assertTrue(SystemIcons.gaveBack(s))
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

    private val s1 = "1".repeat(16)
    private val s2 = "2".repeat(16)
    private val s3 = "3".repeat(16)

    @Test
    fun foldKeepsChecksumsOfBothRuns() {
        val t = SystemIcons.fold(
            "--manifest--\nnew|com.x.y|recfg.png|$s1\nbak|com.x.y|recbg.png|../x\n--journal--\n+sum|com.x.y|recfg.png|$s2\n" +
                "+sum|com.x.y|recbg.png|bad\n-|com.x.y|recbg.png\n",
        )
        assertEquals(setOf(s1, s2), t.sums["com.x.y|recfg.png"])
        assertEquals(setOf("com.x.y|recfg.png"), t.files.keys)
        assertEquals(setOf("com.x.y|recfg.png"), t.sums.keys)
    }

    /** The read step's last part, with full checksums and a line for a link. */
    private fun present(vararg lines: String) = SystemIcons.present("--journal--\nnew|a.b|c.png\n--files--\n" + lines.joinToString("\n") + "\n--end--\n")

    @Test
    fun aFolderTheSystemReplacedIsTheSystems() {
        val t = SystemIcons.fold("--manifest--\nbak|com.x.y|recfg.png|$s1\nnew|com.x.y|nsd.png|$s1\nhid|com.x.y|mat.png\ndir|com.x.y\n")
        val present = present("${s3.repeat(4)}|com.x.y|recfg.png")
        assertEquals(mapOf("com.x.y|recfg.png" to s3), present)
        val (kept, stale) = SystemIcons.reconcile(t, present)
        // (The hidden file too: the system's new folder has none, so the old copy isn't put back into it.)
        assertTrue(kept.files.isEmpty())
        assertEquals(setOf("com.x.y|recfg.png", "com.x.y|nsd.png", "com.x.y|mat.png"), stale.files.keys)
        // Wanted still: the older copies are dropped, and the system's new file backed up anew.
        val s = SystemIcons.script(kept, listOf(SystemIcons.Slot("com.x.y", "", a)), stale, present) { "/src/$it" }
        assertTrue(s.indexOf("forget 'com.x.y' 'recfg.png'") in 0..<s.indexOf("put 'com.x.y' 'recfg.png' '/src/$a/fg.png' '' ''"))
        // No longer wanted: the system's file stays.
        val off = SystemIcons.script(kept, emptyList(), stale, present) { "/src/$it" }
        assertTrue("forget 'com.x.y' 'recfg.png'" in off)
        assertFalse(off.lineSequence().any { it.startsWith("undo_new '") || it.startsWith("undo_bak '") })
    }

    @Test
    fun aFileTheSystemReplacedIsTheSystemsTheRestStays() {
        val t = SystemIcons.fold(
            "--manifest--\nbak|com.x.y|recfg.png|$s1|$s2\nnew|com.x.y|recbg.png|$s1\nhid|com.x.y|mat.png\nhid|com.x.y|day.png\nnew|com.x.z|recfg.png\n" +
                "new|com.x.z|recbg.png\n",
        )
        val (kept, stale) = SystemIcons.reconcile(
            t,
            present("$s2|com.x.y|recfg.png", "$s3|com.x.y|recbg.png", "$s3|com.x.y|day.png", "$s3|com.x.z|recfg.png", "link|com.x.z|recbg.png"),
        )
        assertEquals(setOf("com.x.y|recbg.png", "com.x.y|day.png"), stale.files.keys)
        // (com.x.z was written before checksums were kept.)
        assertEquals(setOf("com.x.y|recfg.png", "com.x.y|mat.png", "com.x.z|recfg.png", "com.x.z|recbg.png"), kept.files.keys)
        assertEquals(mapOf("com.x.y|recfg.png" to setOf(s2)), kept.sums)
    }

    @Test
    fun aPlaceThatHoldsItsFileIsLeftAlone() {
        val slots = listOf(SystemIcons.Slot("com.x.y", "", a))
        val names = mapOf("recbg.png" to "bg.png", "recfg.png" to "fg.png", "rec_night.png" to "fg.png", "nsd.png" to "flat.png")
        val sums = mapOf("/src/$a/bg.png" to s1, "/src/$a/fg.png" to s2, "/src/$a/flat.png" to s3)
        val present = names.entries.associate { (n, src) -> "com.x.y|$n" to sums.getValue("/src/$a/$src") }
        val t = SystemIcons.fold("--manifest--\n" + names.keys.joinToString("") { "new|com.x.y|$it|${present.getValue("com.x.y|$it")}\n" })
        val same = SystemIcons.script(t, slots, present = present, sums = sums) { "/src/$it" }
        assertFalse("put '" in same)
        assertFalse("force-stop" in same)
        assertFalse(SystemIcons.gaveBack(same))
        assertFalse("echo '+sum|" in same)
        assertTrue("new|com.x.y|nsd.png|$s3" in same)
        // (Written before checksums were kept: left alone too, and on record from now on.)
        val old = SystemIcons.fold("--manifest--\n" + names.keys.joinToString("") { "new|com.x.y|$it\n" })
        val noted = SystemIcons.script(old, slots, present = present, sums = sums) { "/src/$it" }
        assertFalse(Regex("(?m)^put '").containsMatchIn(noted))
        assertTrue("echo '+sum|com.x.y|nsd.png|$s3' >> \"\$J\"\n" in noted)
        assertEquals(4, Regex("(?m)^echo '\\+sum").findAll(noted).count())
        // (Another picture, or a file there that HomeTint hasn't on record: written.)
        val changed = SystemIcons.script(t, slots, present = present, sums = sums + ("/src/$a/flat.png" to s1)) { "/src/$it" }
        assertEquals(1, Regex("(?m)^put '").findAll(changed).count())
        assertTrue("put 'com.x.y' 'nsd.png' '/src/$a/flat.png' 'new' '$s1'" in changed)
        assertTrue("force-stop" in changed)
        assertEquals(4, Regex("(?m)^put '").findAll(SystemIcons.script(SystemIcons.fold(""), slots, present = present, sums = sums) { "/src/$it" }).count())
    }

    @Test
    fun settingsThatIgnoreTheFilesAreNamed() {
        fun problem(theme: Int, art: Int = 1, flag: Int = 0) = SystemIcons.settingsProblem("cfg=${(art shl 8) or (theme shl 4)}\nflag=$flag\n")
        for (theme in listOf(1, 2, 4, 6, 7)) assertEquals(null, problem(theme))
        assertEquals(SystemIcons.Problem.STYLE, problem(3))
        assertEquals(SystemIcons.Problem.THEME, problem(5))
        assertEquals(SystemIcons.Problem.THEME, problem(2, flag = 0x10))
        assertEquals(SystemIcons.Problem.ART_PLUS_OFF, problem(2, art = 0))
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
        File(dir, "out.sh").writeText(run {
            val present = SystemIcons.present(state)
            val (tracked, stale) = SystemIcons.reconcile(SystemIcons.fold(state), present)
            SystemIcons.script(tracked, slots, stale, present, deviceSums(state)) { "/data/local/tmp/ht_src/$it" }
        })
    }

    /** Checksums of the device test's pictures ("src=<sha>|<path>" lines of the state). */
    private fun deviceSums(state: String) = state.lineSequence().filter { it.startsWith("src=") }
        .associate { it.removePrefix("src=").split('|').let { (sum, path) -> path to sum.take(16) } }
}

// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import java.io.File
import java.security.MessageDigest
import moe.shiomi.hometint.app.TestContext
import moe.shiomi.hometint.core.Rules
import moe.shiomi.hometint.format.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Updates of community libraries: what is offered, what installs by itself, and what an update installed by itself keeps. */
class LibraryUpdatesTest {
    private val ctx = TestContext()

    @After
    fun tearDown() {
        ctx.delete()
    }

    // (A valid id per letter: 40 hex digits.)
    private fun mask(c: Char) = "i" + "%02x".format(c.code).repeat(20)
    private fun color(c: Char) = "c" + "%02x".format(c.code).repeat(20)

    private val lib = LibraryRef("La", "Theirs", true, 2, 2, version = "1.0", community = "theirs")

    @Test
    fun whatIsDoneAboutANewerVersion() {
        assertEquals(LibraryUpdates.Offer.SHOW, LibraryUpdates.decide(lib, "1.1"))
        assertEquals(LibraryUpdates.Offer.INSTALL, LibraryUpdates.decide(lib.copy(autoUpdate = true), "1.1"))
        // Not newer, or the version the user ignored: nothing (not even installed by itself).
        assertEquals(LibraryUpdates.Offer.NONE, LibraryUpdates.decide(lib, "1.0"))
        assertEquals(LibraryUpdates.Offer.NONE, LibraryUpdates.decide(lib, "0.9"))
        assertEquals(LibraryUpdates.Offer.NONE, LibraryUpdates.decide(lib.copy(autoUpdate = true, ignored = "1.1"), "1.1"))
        // A later version than the ignored one is offered again.
        assertEquals(LibraryUpdates.Offer.INSTALL, LibraryUpdates.decide(lib.copy(autoUpdate = true, ignored = "1.1"), "1.2"))
        // Versions without numbers: any other one counts as new.
        assertEquals(LibraryUpdates.Offer.SHOW, LibraryUpdates.decide(lib.copy(version = "spring"), "summer"))
        // Only libraries from a catalog install by themselves.
        assertEquals(LibraryUpdates.Offer.SHOW, LibraryUpdates.decide(lib.copy(autoUpdate = true, community = null), "1.1"))
        assertEquals(LibraryUpdates.Offer.NONE, LibraryUpdates.decide(lib, ""))
    }

    @Test
    fun onlyDownloadsNobodyAskedForWaitForAnotherNetwork() {
        // (A server that isn't there: whatever is downloaded fails at once.)
        val source = "http://127.0.0.1:1/"
        assertEquals(source, Community.addSource(ctx, source))
        val key = MessageDigest.getInstance("SHA-256").digest(source.toByteArray()).joinToString("") { "%02x".format(it) }.take(24)
        File(ctx.cacheDir, "community/$key").apply { mkdirs() }.resolve("catalog.json").writeText(Json.write(mapOf("format" to 1, "name" to "Test", "libraries" to
            listOf("theirs", "shown").map { mapOf("id" to it, "name" to it, "sha256" to "0".repeat(64), "size" to 10, "url" to source + "files/a.zip", "version" to "1.1") })))
        val auto = lib.copy(autoUpdate = true, communitySource = source)
        Store.init(ctx)
        Store.replaceAll(Config(libraries = listOf(auto, auto.copy(id = "Lb", community = "shown", autoUpdate = false))))
        fun failed() = Failures.kept(ctx).filter { it.job == Failures.Job.LIBRARY }.map { it.id }

        // By itself over a metered network: not downloaded, which is no failure; the version is offered like any other.
        val waited = LibraryUpdates.check(ctx, fetch = false, background = true) { true }
        assertEquals(0 to 1, waited.installed to waited.waiting)
        assertEquals(emptyList<String>(), failed())
        assertEquals(setOf("La", "Lb"), LibraryUpdates.offered(ctx, Store.config.libraries).keys)

        // Over another one, or asked for by the user: downloaded at once.
        for (background in listOf(true, false)) {
            Failures.solved(ctx, Failures.Job.LIBRARY, "La")
            val tried = LibraryUpdates.check(ctx, fetch = false, background = background) { !background }
            assertEquals(0 to 0, tried.installed to tried.waiting)
            assertEquals(listOf("La"), failed())
        }

        // What went wrong before stays told while it waits, and goes once nothing is left to install.
        LibraryUpdates.check(ctx, fetch = false, background = true) { true }
        assertEquals(listOf("La"), failed())
        Store.replaceAll(Config(libraries = listOf(auto.copy(version = "1.1"))))
        LibraryUpdates.check(ctx, fetch = false, background = true) { true }
        assertEquals(emptyList<String>(), failed())
    }

    @Test
    fun aLargeOneIsAskedAboutFirstOverAMeteredNetwork() {
        fun entry(size: Long, sha256: String = "0".repeat(64)) =
            Community.Entry("big", "Big", "", "", emptyMap(), "", null, "1.1", 1, 0, size, sha256, "http://127.0.0.1:1/files/a.zip", emptyList(), null, false)
        val large = entry(Community.LARGE_BYTES + 1)
        assertTrue(Community.asksFirst(ctx, large) { true })
        assertFalse(Community.asksFirst(ctx, large) { false })
        assertFalse(Community.asksFirst(ctx, entry(Community.LARGE_BYTES)) { true })

        // Its zip is here already: nothing is downloaded.
        val zip = File(ctx.cacheDir, "community/files/${large.sha256}.zip").apply { parentFile?.mkdirs() }
        java.io.RandomAccessFile(zip, "rw").use { it.setLength(large.size) }
        assertFalse(Community.asksFirst(ctx, large) { true })
        zip.delete()
    }

    @Test
    fun aLargeUpdateWaitsUnlessItWasAskedFor() {
        val source = "http://127.0.0.1:1/"
        assertEquals(source, Community.addSource(ctx, source))
        val key = MessageDigest.getInstance("SHA-256").digest(source.toByteArray()).joinToString("") { "%02x".format(it) }.take(24)
        File(ctx.cacheDir, "community/$key").apply { mkdirs() }.resolve("catalog.json").writeText(Json.write(mapOf("format" to 1, "name" to "Test", "libraries" to
            listOf(mapOf("id" to "theirs", "name" to "theirs", "sha256" to "0".repeat(64), "size" to Community.LARGE_BYTES + 1, "url" to source + "files/a.zip", "version" to "1.1")))))
        Store.init(ctx)
        Store.replaceAll(Config(libraries = listOf(lib.copy(autoUpdate = true, communitySource = source))))
        fun failed() = Failures.kept(ctx).filter { it.job == Failures.Job.LIBRARY }.map { it.id }

        // The community page was opened over a metered network: left for another one, and still offered.
        assertEquals(1, LibraryUpdates.check(ctx, fetch = false) { true }.waiting)
        assertEquals(emptyList<String>(), failed())
        assertEquals(setOf("La"), LibraryUpdates.offered(ctx, Store.config.libraries).keys)

        // The user tried just this again, or the network isn't metered: downloaded (which fails here).
        for (asked in listOf(true, false)) {
            Failures.solved(ctx, Failures.Job.LIBRARY, "La")
            assertEquals(0, LibraryUpdates.check(ctx, fetch = false, asked = "La".takeIf { asked }) { asked }.waiting)
            assertEquals(listOf("La"), failed())
        }
    }

    @Test
    fun aRecordKeepsWhatItsUndoNeeds() {
        val rule = AppRule(Rules.Kind.FILE, mask('o'), origin = Origin(Origin.KIND_LIBRARY, library = "La", name = "A"))
        val undo = Libraries.UpdateUndo(
            lib.copy(cover = color('v')),
            listOf(LibIcon("A", mask('o'), "com.a"), LibIcon("A", color('o'), "com.a", color = true)),
            mapOf("com.a" to (rule to rule.copy(arg = mask('n'))), "com.b" to (null to AppRule(Rules.Kind.GENERATED))),
            mapOf("com.a" to (ColorRule(color('o'), from = "library") to ColorRule(color('n'), from = "library"))),
        )
        val now = System.currentTimeMillis()
        LibraryUpdates.add(ctx, LibraryUpdates.Record("La", "1.0", "1.1", now, undo))
        val back = LibraryUpdates.records(ctx).single()
        assertEquals("1.0", back.from)
        assertEquals("1.1", back.to)
        assertFalse(back.seen)
        assertEquals(undo.lib, back.undo.lib)
        assertEquals(undo.icons, back.undo.icons)
        assertEquals(undo.rules, back.undo.rules)
        assertEquals(undo.colorRules, back.undo.colorRules)
        // Its files stay until it goes.
        val (masks, colors) = LibraryUpdates.heldFiles(ctx)
        assertEquals(setOf(mask('o')), masks)
        assertEquals(setOf(color('o'), color('v')), colors)

        // A second update of the same library before the first was looked at: one record, from the first version, its
        // Undo back to before the first.
        val second = Libraries.UpdateUndo(lib.copy(version = "1.1"), listOf(LibIcon("A", mask('n'), "com.a")),
            mapOf("com.a" to (rule.copy(arg = mask('n')) to rule.copy(arg = mask('p')))), emptyMap())
        LibraryUpdates.add(ctx, LibraryUpdates.Record("La", "1.1", "1.2", now + 1, second))
        val merged = LibraryUpdates.records(ctx).single()
        assertEquals("1.0", merged.from)
        assertEquals("1.2", merged.to)
        assertEquals("1.0", merged.undo.lib.version)
        assertEquals(rule to rule.copy(arg = mask('p')), merged.undo.rules["com.a"])

        // Looked at: kept (for its Undo there), no longer new; the next update starts a record of its own.
        LibraryUpdates.markSeen(ctx, "La", now + 1)
        assertTrue(LibraryUpdates.records(ctx).single().seen)
        LibraryUpdates.add(ctx, LibraryUpdates.Record("La", "1.2", "1.3", now + 2, second.let { Libraries.UpdateUndo(lib.copy(version = "1.2"), it.icons, it.rules, it.colorRules) }))
        val fresh = LibraryUpdates.records(ctx).single()
        assertEquals("1.2", fresh.from)
        assertEquals("1.2", fresh.undo.lib.version)
        assertFalse(fresh.seen)

        LibraryUpdates.remove(ctx, "La", now + 2)
        assertTrue(LibraryUpdates.records(ctx).isEmpty())
    }

    @Test
    fun savedSchemesFollowAnUpdateAndItsUndo() {
        Store.init(ctx)
        fun rule(file: String, name: String) = AppRule(Rules.Kind.FILE, file, origin = Origin(Origin.KIND_LIBRARY, library = "La", name = name))
        fun colour(file: String, label: String = "Theirs") = ColorRule(file, from = "library", label = label)
        val first = Config(libraries = listOf(lib, LibraryRef("Lb", "Other", true, 0, 0, color = 1)),
            rules = mapOf("com.a" to rule(mask('o'), "A")), colorRules = mapOf("com.a" to colour(color('o'))))
        // Not the one in use: other apps, and a picture of another library that the new version has as well.
        val other = first.copy(rules = mapOf("com.x" to rule(mask('p'), "B")), colorRules = mapOf("com.y" to colour(color('n'), "Other")))
        // One with an app the new version drops: the update goes by the icon's name, its Undo back to that very picture.
        val dropped = first.copy(rules = mapOf("com.c" to rule(mask('s'), "B")))
        val saved = listOf(Scheme.of("L1", "In use", first), Scheme.of("L2", "Another", other), Scheme.of("L3", "Dropped", dropped))
        Store.replaceAll(first.copy(schemes = saved))
        val old = listOf(LibIcon("A", mask('o'), "com.a"), LibIcon("B", mask('p'), "com.b"), LibIcon("B", mask('s'), "com.c"), LibIcon("A", color('o'), "com.a", color = true))
        Store.writeLibrary("La", old)
        Store.writeLibrary("Lb", listOf(LibIcon("A", color('n'), "com.a", color = true)))
        fun inUse() = Store.config.schemes.filter { it.isUsed(Store.config) }.map { it.id }
        assertEquals(listOf("L1"), inUse())

        val new = listOf(LibIcon("A", mask('q'), "com.a"), LibIcon("B", mask('r'), "com.b"), LibIcon("A", color('n'), "com.a", color = true))
        val (_, undo) = Libraries.replaceLibrary("La", Libraries.Made(new, zip = true) { id, _ -> lib.copy(id = id, version = "1.1") })
        assertEquals(listOf("L1"), inUse())
        assertEquals(mask('q'), Store.config.schemes[0].look.rules.getValue("com.a").arg)
        assertEquals(color('n'), Store.config.schemes[0].look.colorRules.getValue("com.a").file)
        assertEquals(mask('r'), Store.config.schemes[1].look.rules.getValue("com.x").arg)
        assertEquals(mask('r'), Store.config.schemes[2].look.rules.getValue("com.c").arg)
        // Saved since, with an icon of the new version chosen since: as the look in use, it stays so after the Undo.
        Store.update { c -> c.copy(rules = c.rules + ("com.z" to rule(mask('r'), "B"))) }
        val since = Scheme.of("L4", "Since", Store.config)
        Store.update { c -> c.copy(schemes = c.schemes + since) }

        // One installed by itself is undone from its record.
        LibraryUpdates.add(ctx, LibraryUpdates.Record("La", "1.0", "1.1", System.currentTimeMillis(), undo))
        Libraries.undo(LibraryUpdates.records(ctx).single().undo)
        assertEquals(saved + since, Store.config.schemes)
        assertEquals(first.rules + ("com.z" to rule(mask('r'), "B")), Store.config.rules)
        Store.io.submit {}.get()
    }

    @Test
    fun aRecordKnowsTheEntryItsUpdateLeft() {
        fun undo(before: LibraryRef, after: LibraryRef) = Libraries.UpdateUndo(before, emptyList(), emptyMap(), emptyMap(), after = after)
        val v2 = lib.copy(version = "1.1")
        val now = System.currentTimeMillis()
        LibraryUpdates.add(ctx, LibraryUpdates.Record("La", "1.0", "1.1", now, undo(lib, v2)))
        assertEquals(v2, LibraryUpdates.records(ctx).single().undo.after)

        // Switched off by the user before the next one: the Undo of both leaves it off.
        val off = v2.copy(enabled = false)
        val v3 = off.copy(version = "1.2")
        LibraryUpdates.add(ctx, LibraryUpdates.Record("La", "1.1", "1.2", now + 1, undo(off, v3)))
        val both = LibraryUpdates.records(ctx).single().undo
        assertEquals("1.0", both.lib.version)
        assertFalse(both.lib.enabled)
        assertEquals(v3, both.after)

        // Updated by hand since: no Undo to a version before both; other libraries' records stay.
        val other = lib.copy(id = "Lb")
        LibraryUpdates.add(ctx, LibraryUpdates.Record("Lb", "1.0", "1.1", now + 2, undo(other, other.copy(version = "1.1"))))
        LibraryUpdates.forget(ctx, "La")
        assertEquals(listOf("Lb"), LibraryUpdates.records(ctx).map { it.lib })
    }

    @Test
    fun oldRecordsGo() {
        val undo = Libraries.UpdateUndo(lib, emptyList(), emptyMap(), emptyMap())
        LibraryUpdates.add(ctx, LibraryUpdates.Record("La", "1.0", "1.1", System.currentTimeMillis() - LibraryUpdates.KEEP_MS - 1, undo))
        assertTrue(LibraryUpdates.records(ctx).isEmpty())
        assertTrue(File(ctx.filesDir, "library_updates.json").isFile)
        // (Added today, looked at with the clock set back: kept, its Undo still needs its icons.)
        LibraryUpdates.add(ctx, LibraryUpdates.Record("La", "1.0", "1.1", System.currentTimeMillis() + 86_400_000L, undo))
        assertEquals(1, LibraryUpdates.records(ctx).size)
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import moe.shiomi.hometint.core.Rules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Updating a library in place: what stays the user's, and where per-app settings go. */
class LibraryUpdateTest {
    private fun mask(c: Char) = "i" + c.toString().repeat(40)
    private fun color(c: Char) = "c" + c.toString().repeat(40)

    @Test
    fun mergeKeepsWhatTheUserChose() {
        val old = LibraryRef("Lold", "My name", true, 3, 2, author = "a", version = "1.0", shape = ColorShape.SYSTEM,
            community = "abc", libId = "x.y.z", source = LibSource(LibSource.CREATED), renamed = true)
        val new = LibraryRef("Lnew", "Author's name", false, 5, 4, author = "b", version = "1.1", shape = ColorShape.KEEP,
            translations = mapOf("en" to LocalText("Name", "About")))
        val m = Libraries.merged(old, new)
        assertEquals("Lold", m.id)
        assertTrue(m.enabled)
        assertEquals("My name", m.name) // renamed by the user
        assertEquals(ColorShape.SYSTEM, m.shape) // chosen when applied
        assertEquals("1.1", m.version)
        assertEquals("b", m.author)
        assertEquals(5, m.count)
        assertEquals("abc", m.community)
        assertEquals("x.y.z", m.libId)
        assertEquals(LibSource.CREATED, m.source?.kind)
        // The translated name gives way to the user's; the description stays.
        assertEquals(LocalText(null, "About"), m.translations["en"])

        val off = Libraries.merged(old.copy(enabled = false, renamed = false), new)
        assertEquals("Author's name", off.name)
        assertEquals(ColorShape.KEEP, off.shape) // not applied yet: the author's new suggestion
        assertFalse(off.enabled)
    }

    @Test
    fun anUndoKeepsWhatTheUserChangedSince() {
        val before = LibraryRef("L1", "Theirs", true, 3, 2, version = "1.0", shape = ColorShape.SYSTEM, autoUpdate = true,
            translations = mapOf("en" to LocalText("Name", "About")))
        // The update brought colour icons: switched off by it.
        val after = before.copy(name = "Theirs, new", enabled = false, version = "1.1", color = 4)
        // Nothing changed since: all as it was.
        assertEquals(before, Libraries.restored(after, before, after))
        // Updating by itself switched off, another shape and a name of the user's own since: these stay.
        val now = after.copy(autoUpdate = false, shape = ColorShape.KEEP, name = "Mine", renamed = true)
        val r = Libraries.restored(now, before, after)
        assertFalse(r.autoUpdate)
        assertEquals(ColorShape.KEEP, r.shape)
        assertEquals("Mine", r.name)
        assertTrue(r.renamed)
        assertEquals(LocalText(null, "About"), r.translations["en"])
        assertTrue(r.enabled)
        assertEquals("1.0", r.version)
        assertEquals(0, r.color)
        // Recorded by an earlier HomeTint, without the entry after it.
        assertEquals(before, Libraries.restored(now, before, null))
    }

    @Test
    fun mergeRules() {
        val old = LibraryRef("Lold", "Mine", true, 3, 2, renamed = true, shape = ColorShape.SYSTEM,
            source = LibSource(LibSource.PACK, pack = "com.pack"))
        // New colour icons: switched off, so turning it on asks how they are drawn.
        assertFalse(Libraries.merged(old, LibraryRef("Lnew", "Theirs", false, 3, 2, color = 4)).enabled)
        // From a zip: how it was made here no longer applies.
        assertEquals(null, Libraries.merged(old, LibraryRef("Lnew", "Theirs", false, 3, 2), zip = true).source)
        // Made on the create page: its name and shape win.
        val edited = Libraries.merged(old, LibraryRef("Lnew", "Typed", false, 3, 2, shape = ColorShape.KEEP), edited = true)
        assertEquals("Typed", edited.name)
        assertFalse(edited.renamed)
        assertEquals(ColorShape.KEEP, edited.shape)
    }

    @Test
    fun remapPrefersTheRulesOwnApp() {
        // Two apps share one drawable (one file): each rule follows its own app's icon.
        val old = listOf(LibIcon("A", mask('a'), "com.a"), LibIcon("B", mask('a'), "com.b"))
        val new = listOf(LibIcon("A", mask('x'), "com.a"), LibIcon("B", mask('y'), "com.b"))
        val rule = AppRule(Rules.Kind.FILE, mask('a'), origin = Origin(Origin.KIND_LIBRARY, library = "Lx", name = "B"))
        val r = Libraries.remap(Config(rules = mapOf("com.b" to rule)), "Lx", old, new)
        assertEquals(mask('y'), r.rules["com.b"]?.arg)
        assertEquals("B", r.rules["com.b"]?.origin?.name)
    }

    @Test
    fun remapMovesSettingsToTheNewIcons() {
        val old = listOf(
            LibIcon("Chrome", mask('a'), "com.android.chrome"),
            LibIcon("Star", mask('b'), null),
            LibIcon("Chrome", color('a'), "com.android.chrome", color = true),
            LibIcon("Gone", mask('c'), "com.gone"),
        )
        val new = listOf(
            LibIcon("Chrome", mask('d'), "com.android.chrome"),
            LibIcon("Star", mask('e'), null),
            LibIcon("Chrome", color('d'), "com.android.chrome", color = true),
        )
        fun rule(file: String, lib: String) = AppRule(Rules.Kind.FILE, file, origin = Origin(Origin.KIND_LIBRARY, library = lib, name = "x"))
        val c = Config(
            rules = mapOf(
                "com.a" to rule(mask('a'), "Lx"), // by app
                "com.b" to rule(mask('b'), "Lx"), // by name (no app)
                "com.c" to rule(mask('c'), "Lx"), // not in the new version: kept
                "com.d" to rule(mask('a'), "Lother"), // another library's
                "com.e" to AppRule(Rules.Kind.GENERATED),
            ),
            colorRules = mapOf(
                "com.a" to ColorRule(color('a'), from = "library"),
                "com.b" to ColorRule(color('a'), from = "pack"),
            ),
        )
        val r = Libraries.remap(c, "Lx", old, new)
        assertEquals(mask('d'), r.rules["com.a"]?.arg)
        assertEquals("Chrome", r.rules["com.a"]?.origin?.name)
        assertEquals(mask('e'), r.rules["com.b"]?.arg)
        assertEquals(mask('c'), r.rules["com.c"]?.arg)
        assertEquals(mask('a'), r.rules["com.d"]?.arg)
        assertEquals(Rules.Kind.GENERATED, r.rules["com.e"]?.kind)
        assertEquals(color('d'), r.colorRules["com.a"]?.file)
        assertEquals(color('a'), r.colorRules["com.b"]?.file) // from an icon pack, not a library
    }

    @Test
    fun packTargets() {
        assertEquals("com.x/com.x.Main", LibraryMaker.packTarget("ComponentInfo{com.x/com.x.Main}"))
        assertEquals("com.x/com.x.Main", LibraryMaker.packTarget("ComponentInfo{com.x/.Main}"))
        assertEquals("com.x", LibraryMaker.packTarget("ComponentInfo{com.x}"))
        assertEquals(null, LibraryMaker.packTarget("ComponentInfo{{bad/x}"))
    }
}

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

    /** Saved schemes' icons move as the look in use does, each scheme's own; what isn't the library's stays. */
    @Test
    fun remapMovesSavedSchemesToo() {
        val old = listOf(LibIcon("A", mask('a'), "com.a"), LibIcon("B", mask('b'), "com.b"))
        val new = listOf(LibIcon("A", mask('c'), "com.a"), LibIcon("B", mask('d'), "com.b"))
        fun rule(file: String, name: String, lib: String = "Lx") = AppRule(Rules.Kind.FILE, file, origin = Origin(Origin.KIND_LIBRARY, library = lib, name = name))
        val now = Config(rules = mapOf("com.a" to rule(mask('a'), "A")))
        val saved = Config(rules = mapOf("com.a" to rule(mask('b'), "B"), "com.b" to rule(mask('b'), "B", lib = "Lother")))
        val r = Libraries.remap(now.copy(schemes = listOf(Scheme.of("L1", "One", now), Scheme.of("L2", "Two", saved))), "Lx", old, new)
        assertEquals(r.rules, r.schemes[0].look.rules)
        assertEquals(mapOf("com.a" to rule(mask('d'), "B"), "com.b" to rule(mask('b'), "B", lib = "Lother")), r.schemes[1].look.rules)
        assertEquals(listOf("One", "Two"), r.schemes.map { it.name })
    }

    /** A picture two libraries share, picked from the other one: that library didn't change. */
    @Test
    fun remapLeavesAnotherLibrarysColourIcon() {
        val old = listOf(LibIcon("A", "c-old", "com.a", color = true))
        val new = listOf(LibIcon("A", "c-new", "com.a", color = true))
        val theirs = ColorRule("c-old", from = "library", label = "Other")
        val c = Config(colorRules = mapOf("com.a" to ColorRule("c-old", from = "library", label = "Mine"), "com.b" to theirs))
        val r = Libraries.remap(c, "Lx", old, new, elsewhere = setOf(theirs))
        assertEquals("c-new", r.colorRules.getValue("com.a").file)
        assertEquals(theirs, r.colorRules.getValue("com.b"))
    }

    @Test
    fun packTargets() {
        assertEquals("com.x/com.x.Main", LibraryMaker.packTarget("ComponentInfo{com.x/com.x.Main}"))
        assertEquals("com.x/com.x.Main", LibraryMaker.packTarget("ComponentInfo{com.x/.Main}"))
        assertEquals("com.x", LibraryMaker.packTarget("ComponentInfo{com.x}"))
        assertEquals(null, LibraryMaker.packTarget("ComponentInfo{{bad/x}"))
    }

    /** A version made here keeps the cover chosen for the library and who drew it; a zip's own cover counts first. */
    @Test
    fun coverAndDesignerStay() {
        val chosen = "c" + "a".repeat(40)
        val packs = "c" + "b".repeat(40)
        val old = LibraryRef("L1", "Mine", false, 3, 2, cover = chosen, designer = "Someone")
        val new = LibraryRef("Lnew", "Mine", false, 3, 2)
        assertEquals(chosen, Libraries.merged(old, new.copy(cover = packs), edited = true).cover)
        assertEquals(packs, Libraries.merged(old.copy(cover = null), new.copy(cover = packs)).cover)
        assertEquals(packs, Libraries.merged(old, new.copy(cover = packs), zip = true).cover)
        assertEquals(chosen, Libraries.merged(old, new, zip = true).cover)
        assertEquals("Someone", Libraries.merged(old, new).designer)
        assertEquals("Other", Libraries.merged(old, new.copy(designer = "Other")).designer)
    }

    /** Icons replaced by hand stay in a new version, for their own app and kind only; saved and read back so. */
    @Test
    fun replacedIconsStay() {
        fun mono(target: String?, file: String, edited: Boolean = false) = LibIcon("n", "i" + file.repeat(40), target, edited = edited)
        fun color(target: String?, file: String, edited: Boolean = false) = LibIcon("n", "c" + file.repeat(40), target, color = true, edited = edited)
        val old = listOf(mono("com.a", "1", edited = true), color("com.a", "2"), mono("com.b", "3"), mono("com.c/.X", "4", edited = true), color("com.gone", "5"), mono(null, "6"))
        val made = listOf(mono("com.a", "7"), color("com.a", "8"), mono("com.b", "9"), mono("com.c", "a"))
        val now = LibraryMaker.withEdited(made, old)
        assertEquals(listOf(old[0], made[1], made[2], made[3].copy(file = old[3].file, edited = true)), now)
        // (Both entries there: the replaced one's own only.)
        val two = listOf(mono("com.c", "a"), mono("com.c/.X", "b"))
        assertEquals(listOf(two[0], two[1].copy(file = old[3].file, edited = true)), LibraryMaker.withEdited(two, old))
        val offered = setOf("com.a", "com.b", "com.c")
        assertEquals(listOf(old[4], old[5]), LibraryMaker.keptIcons(old, LibraryMaker.Content.BOTH, offered))
        assertEquals(listOf(old[5]), LibraryMaker.keptIcons(old, LibraryMaker.Content.MONO, offered))
        assertEquals(old.filter { it.edited }.map { it.file }, Config.libIconsFromJson(Config.libIconsToJson(old)).filter { it.edited }.map { it.file })
    }
}

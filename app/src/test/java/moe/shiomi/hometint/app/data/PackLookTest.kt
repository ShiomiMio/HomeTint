// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import moe.shiomi.hometint.app.TestContext
import moe.shiomi.hometint.app.data.IconPackExport.Record
import moe.shiomi.hometint.app.data.IconPackExport.Style
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

/** The shape and size a pack gives its icons: which packs have a look of their own. */
class PackLookTest {
    private val ctx = TestContext()

    @Before
    fun setUp() = Store.init(ctx)

    @After
    fun tearDown() {
        ctx.delete()
    }

    private fun pack(style: Style = Style.COLOR, shape: PackShape = PackShape.SYSTEM, cut: Boolean = false, size: Float = 1f) =
        Record("p", "p", 1, style, false, 0, "", 0, shape = shape, cut = cut, size = size)

    @Test
    fun onlyColourPacksWithAShapeOrSizeOfTheirOwnHaveOne() {
        assertNull(PackLook.of(pack()))
        // (A shape for OriginOS only: its launcher cuts the icons.)
        assertNull(PackLook.of(pack(shape = PackShape.CIRCLE)))
        // (Monet icons are the launcher's to shape, and sized as glyphs.)
        assertNull(PackLook.of(pack(Style.MONET, PackShape.CIRCLE, cut = true, size = 0.8f)))
        assertEquals(PackShape.SYSTEM, PackLook.of(pack(cut = true))?.shape)
        assertEquals(PackShape.CIRCLE, PackLook.of(pack(shape = PackShape.CIRCLE, cut = true))?.shape)
        // Icons as they are have no shape to be cut to.
        assertNull(PackLook.of(pack(shape = PackShape.OPEN, cut = true)))
        assertNull(PackLook.of(pack(size = 0.8f))?.shape)
        assertEquals(0.8f, PackLook.of(pack(size = 0.8f))?.size)
    }

    @Test
    fun differentLooksHaveDifferentNames() {
        val names = listOf(pack(cut = true), pack(shape = PackShape.CIRCLE, cut = true), pack(size = 0.8f), pack(cut = true, size = 0.8f)).map { PackLook.of(it)?.id }
        assertEquals(names.size, names.toSet().size)
        assertEquals(PackLook.of(pack(cut = true))?.id, PackLook.of(pack(cut = true))?.id)
    }

    @Test
    fun aLookCountsInTheStampAndNothingElseChangesIt() {
        val c = IconPackExport.libraryConfig(LibraryRef("L", "L", true, 1, 1))
        fun stamp(r: Record) = IconPackExport.settingsOf(c, r.style, r.shape, 1, null, PackLook.of(r))
        assertEquals(IconPackExport.settingsOf(c, Style.COLOR, PackShape.SYSTEM, 1), stamp(pack()))
        assertEquals(stamp(pack()), IconPackExport.settingsOf(c, Style.COLOR, PackShape.SYSTEM, 1, range = IconPackExport.Range.ALL))
        val tints = listOf(null, PackColors.PLAIN, 0, 120).map { IconPackExport.settingsOf(c, Style.MONET, PackShape.SYSTEM, 1, tint = it) }
        assertEquals(tints.size, tints.toSet().size)
        assertEquals(IconPackExport.settingsOf(c, Style.MONET, PackShape.SYSTEM, 1), tints[0])
        val ranges = IconPackExport.Range.entries.map { IconPackExport.settingsOf(c, Style.COLOR, PackShape.SYSTEM, 1, range = it) }
        assertEquals(ranges.size, ranges.toSet().size)
        assertNotEquals(stamp(pack()), stamp(pack(cut = true)))
        assertNotEquals(stamp(pack(cut = true)), stamp(pack(cut = true, size = 0.9f)))
    }

    @Test
    fun aMonetPacksSizeIsBesideHomeTints() {
        val c = IconPackExport.libraryConfig(LibraryRef("L", "L", true, 1, 1)).copy(scale = 0.8f)
        assertEquals(0.4f, IconPackExport.sized(c, 0.5f).scale, 0.001f)
        // (Within what a size can be.)
        assertEquals(1.5f, IconPackExport.sized(c.copy(scale = 1.4f), 1.5f).scale, 0.001f)
    }
}

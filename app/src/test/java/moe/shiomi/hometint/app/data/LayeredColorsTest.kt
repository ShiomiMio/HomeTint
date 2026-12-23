// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import java.io.File
import moe.shiomi.hometint.app.TestContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

/** The layers of colour icons as they are published to launchers that move them apart. */
class LayeredColorsTest {
    private val ctx = TestContext()

    private fun color(c: Char) = "c" + "%02x".format(c.code).repeat(20)

    private val shaped = LibraryRef("Lcut", "Cut", true, 0, 0, color = 3, shape = ColorShape.SYSTEM)
    private val kept = LibraryRef("Lkept", "As made", true, 0, 0, color = 1, shape = ColorShape.KEEP)

    @Before
    fun setUp() {
        Store.init(ctx)
        File(ctx.filesDir, "config.json").delete()
        Store.writeLibrary("Lcut", listOf('a', 'b', 'c').map { LibIcon("$it", color(it), "com.$it", color = true) })
        Store.writeLibrary("Lkept", listOf(LibIcon("d", color('d'), "com.d", color = true)))
        Store.writePackExtras("Lcut", PackExtras(
            layers = mapOf(color('a') to PackExtras.Layers(color('e'), color('f')), color('b') to PackExtras.Layers(color('e'), null)),
            darks = mapOf(color('c') to color('g')),
        ))
        Store.writePackExtras("Lkept", PackExtras(
            layers = mapOf(color('d') to PackExtras.Layers(color('h'), color('i'))), darks = mapOf(color('d') to color('g')),
        ))
    }

    @After
    fun tearDown() {
        // (The store keeps them in memory for the tests after this one.)
        for (id in listOf("Lcut", "Lkept")) Store.writePackExtras(id, null)
        ctx.delete()
    }

    private fun layered(c: Config) = Store.layeredColors(c, Store.colorMap(c, null))

    @Test
    fun bothLayersOfIconsCutToTheShape() {
        val c = Config(libraries = listOf(shaped, kept), colorRules = mapOf("com.x" to ColorRule(null)))
        val out = layered(c)
        // (No picture for dark mode: its place stays empty.)
        assertEquals("${color('a')}:system::${color('e')}:${color('f')}", out["com.a"])
        // One layer alone is no icon.
        assertEquals("${color('b')}:system", out["com.b"])
        assertEquals("${color('c')}:system:${color('g')}", out["com.c"])
        // Drawn as made: its picture.
        assertEquals("${color('d')}:keep:${color('g')}", out["com.d"])
        assertEquals("-", out["com.x"])
    }

    @Test
    fun andOfThoseFillingIt() {
        val c = Config(libraries = listOf(shaped, kept), fillShape = true)
        assertEquals("${color('d')}:keep:${color('g')}:${color('h')}:${color('i')}", layered(c)["com.d"])
    }
}

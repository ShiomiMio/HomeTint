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

    /** Another library by the same author holds the same icons, with pictures for dark mode and layers beside them. */
    @Test
    fun aLibrarySwitchedOffAddsNothingToTheOneInUse() {
        val off = LibraryRef("Loff", "Dark too", false, 0, 0, color = 2, shape = ColorShape.SYSTEM)
        Store.writeLibrary("Loff", listOf('b', 'j').map { LibIcon("$it", color(it), "com.$it", color = true) })
        Store.writePackExtras("Loff", PackExtras(
            layers = mapOf(color('b') to PackExtras.Layers(color('h'), color('i')), color('j') to PackExtras.Layers(color('h'), color('i'))),
            darks = mapOf(color('b') to color('g'), color('j') to color('g')),
        ))
        try {
            val c = Config(libraries = listOf(off, shaped))
            assertEquals(layered(Config(libraries = listOf(shaped))), layered(c))
            // An icon picked from it for one app comes with both; the same icon of the library in use stays that one's.
            val picked = c.copy(colorRules = mapOf(
                "com.x" to ColorRule(color('j'), ColorShape.SYSTEM, "library"), "com.y" to ColorRule(color('b'), ColorShape.SYSTEM, "library"),
            ))
            assertEquals("${color('j')}:system:${color('g')}:${color('h')}:${color('i')}", layered(picked)["com.x"])
            assertEquals("${color('b')}:system", layered(picked)["com.y"])
            assertEquals("${color('b')}:system", layered(picked)["com.b"])
            // Applied, it gives what it has, as before.
            assertEquals("${color('b')}:system:${color('g')}", Store.colorMap(c.copy(libraries = listOf(shaped, off.copy(enabled = true))), null)["com.b"])
        } finally {
            Store.dropLibrary("Loff")
        }
    }
}

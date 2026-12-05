// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Which pack icon an app takes, as launchers pick it: system apps' entry points differ between ROMs, while packs keep
 * one name for each (only ~60 of a user's apps were found when an exact entry point was required). And what a pack
 * draws for the apps it has no icon for (its back plate, mask, picture on top and scale).
 */
class IconPackIndexTest {
    private fun item(drawable: String, vararg components: String) = IconPacks.Item(drawable, components.toList())

    @Test
    fun ownEntryPointFirst() {
        val index = IconPacks.Index(listOf(
            item("pkg_only", "ComponentInfo{com.a}"),
            item("other_act", "ComponentInfo{com.a/com.a.Other}"),
            item("main", "ComponentInfo{com.a/com.a.Main}"),
        ))
        assertEquals("main", index.item("com.a", "com.a.Main")?.drawable)
    }

    @Test
    fun shortEntryPointName() {
        val index = IconPacks.Index(listOf(item("other", "ComponentInfo{com.a/com.a.Other}"), item("main", "ComponentInfo{com.a/.Main}")))
        assertEquals("main", index.item("com.a", "com.a.Main")?.drawable)
    }

    @Test
    fun packageEntryBeforeAnotherEntryPoint() {
        val index = IconPacks.Index(listOf(item("other_act", "ComponentInfo{com.a/com.a.Other}"), item("pkg_only", "ComponentInfo{com.a/}")))
        assertEquals("pkg_only", index.item("com.a", "com.a.Main")?.drawable)
    }

    @Test
    fun anotherEntryPointOfThePackage() {
        // A system app whose entry point on this ROM isn't the one the pack names.
        val index = IconPacks.Index(listOf(
            item("calculator", "ComponentInfo{com.android.calculator2/com.android.calculator2.Calculator}"),
            item("calculator_alt", "ComponentInfo{com.android.calculator2/com.android.calculator2.Other}"),
        ))
        assertEquals("calculator", index.item("com.android.calculator2", "com.oplus.calculator.Main")?.drawable)
        assertEquals("calculator", index.item("com.android.calculator2", null)?.drawable)
    }

    @Test
    fun otherPackagesDontMatch() {
        val index = IconPacks.Index(listOf(item("a", "ComponentInfo{com.a/com.a.Main}"), item("bad", "ComponentInfo{/com.b.Main}")))
        assertNull(index.item("com.ab", "com.a.Main"))
        assertNull(index.item("com.b", "com.b.Main"))
        assertNull(index.item("", "com.b.Main"))
    }

    @Test
    fun fallbackTags() {
        val r = IconPacks.Fallback.Reader()
        r.tag("iconback", listOf("img1" to "back_1", "img2" to "back_2", "img3" to "back_1"))
        r.tag("iconmask", listOf("img1" to "mask"))
        r.tag("iconmask", listOf("img1" to "mask_2"))
        r.tag("iconupon", listOf("img1" to "upon"))
        r.tag("scale", listOf("factor" to " 0.8 "))
        assertEquals(IconPacks.Fallback(listOf("back_1", "back_2"), "mask", "upon", 0.8f), r.result())
    }

    @Test
    fun fallbackNamesAndScaleChecked() {
        val r = IconPacks.Fallback.Reader()
        r.tag("iconback", listOf("img1" to "../evil", "img2" to "", "img3" to "ok_back"))
        r.tag("scale", listOf("factor" to "9"))
        r.tag("scale", listOf("factor" to "abc"))
        r.tag("scale", listOf("factor" to "-1"))
        assertEquals(IconPacks.Fallback(listOf("ok_back"), null, null, 1f), r.result())
    }

    @Test
    fun scaleAloneDrawsNothing() {
        val r = IconPacks.Fallback.Reader()
        r.tag("scale", listOf("factor" to "0.7"))
        assertNull(r.result())
    }

    @Test
    fun samePlateEveryTime() {
        val first = IconPacks.Fallback.backIndex("com.a", 3)
        assertEquals(first, IconPacks.Fallback.backIndex("com.a", 3))
        // (Negative hash codes too: always one of the plates.)
        for (seed in listOf("com.a", "com.b.c", "x", "")) {
            val i = IconPacks.Fallback.backIndex(seed, 5)
            assert(i in 0 until 5) { "$seed -> $i" }
        }
        assertEquals(0, IconPacks.Fallback.backIndex("anything", 1))
    }
}

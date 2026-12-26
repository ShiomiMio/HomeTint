// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Whose theme app reads the themes written here: it decides their folder and extension. */
class HwtThemesTest {
    private fun honor(vararg apps: String, magic: Boolean = false, maker: String = "HUAWEI") =
        HwtThemes.honorThemes(installed = { it in apps }, magic = magic, maker = maker)

    @Test
    fun theThemeAppDecides() {
        val huawei = "com.huawei.android.thememanager"
        // (An Honor 30: Huawei made it, its brand is HONOR, its system and theme app are Huawei's.)
        assertFalse(honor(huawei))
        assertFalse(honor(huawei, maker = "HONOR"))
        assertTrue(honor("com.hihonor.android.thememanager", magic = true, maker = "HONOR"))
    }

    @Test
    fun withoutOneTheSystemOrTheMakerDoes() {
        assertTrue(honor(magic = true, maker = "HONOR"))
        assertTrue(honor(maker = "Honor"))
        assertFalse(honor())
    }
}

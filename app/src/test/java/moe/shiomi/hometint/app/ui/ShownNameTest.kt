// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class ShownNameTest {
    @Test
    fun anAppsFileIsCalledAsTheApp() {
        assertEquals("ai.x.grok", shownName("ai.x.grok/monochrome"))
        assertEquals("cmb.pb", shownName("cmb.pb/icon"))
        assertEquals("com.oppo.store/com.oppo.store.Festival", shownName("com.oppo.store/com.oppo.store.Festival_monochrome"))
    }

    @Test
    fun otherNamesStay() {
        for (n in listOf("Downloads", "app_icon", "com.sukisu.ultra", "icons/icon", "回收站 2")) assertEquals(n, shownName(n))
    }
}

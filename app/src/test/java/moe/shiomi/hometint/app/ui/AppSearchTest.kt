// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What a search on the app icons page finds: also what is listed while several of its results are chosen. */
class AppSearchTest {
    @Test
    fun appsAreFoundByNameOrPackage() {
        assertTrue(found("Google Maps", "com.google.android.apps.maps", "maps"))
        assertTrue(found("微信", "com.tencent.mm", "TENCENT"))
        assertTrue(found("微信", "com.tencent.mm", "微信"))
        assertFalse(found("微信", "com.tencent.mm", "google"))
    }
}

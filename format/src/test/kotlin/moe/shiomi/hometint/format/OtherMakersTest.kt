// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2027 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.format

import moe.shiomi.hometint.format.OtherMakers.Maker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which apps come only with the systems of other makers' phones. */
class OtherMakersTest {
    private val oppo = setOf(Maker.OPPO)

    @Test
    fun otherMakersSystemAppsAreOthers() {
        for (p in listOf("com.huawei.camera", "com.huawei.systemmanager", "com.hihonor.contacts", "com.miui.securitycenter", "com.miui.gallery",
            "com.vivo.gallery", "com.android.BBKClock", "com.android.bbkmusic", "com.sec.android.app.clockpackage", "com.samsung.android.dialer",
            "com.example.android.notepad", "com.android.thememanager")) assertTrue(p, OtherMakers.only(p, oppo))
    }

    @Test
    fun aPhonesOwnMakersAppsAreNot() {
        for (p in listOf("com.coloros.calendar", "com.oplus.camera", "com.heytap.market", "com.oneplus.note")) {
            assertFalse(p, OtherMakers.only(p, oppo))
            assertTrue(p, OtherMakers.only(p, setOf(Maker.XIAOMI)))
        }
        // (A phone of a maker not named here has none of them.)
        assertTrue(OtherMakers.only("com.coloros.calendar", emptySet()))
    }

    @Test
    fun appsAnyoneCanInstallStay() {
        for (p in listOf("com.tencent.mm", "com.huawei.health", "com.huawei.smarthome", "com.hihonor.health", "com.xiaomi.smarthome", "com.mi.health",
            "com.miui.huanji", "com.vivo.easyshare", "com.coloros.backuprestore", "com.sec.android.easyMover", "com.duokan.reader",
            "com.google.android.contacts", "com.android.chrome", "com.android.vending",
            // What every phone has, without a launcher entry.
            "com.android.systemui", "com.android.phone", "com.android.stk", "com.android.permissioncontroller", "com.android.settings",
            // Apps of others whose names look like a system's.
            "com.android.bankabc", "com.android.dazhihui", "com.android.icredit", "com.baidu.input_oppo", "com.yidian.xiaomi")) {
            for (m in Maker.entries) assertFalse(p, OtherMakers.only(p, setOf(m)))
        }
    }

    @Test
    fun aPhonesMakersAreReadFromItsNames() {
        assertEquals(setOf(Maker.OPPO), Maker.of("OnePlus", "OnePlus"))
        assertEquals(setOf(Maker.XIAOMI), Maker.of("Xiaomi", "POCO"))
        assertEquals(setOf(Maker.VIVO), Maker.of("vivo", "iQOO"))
        assertEquals(setOf(Maker.HUAWEI, Maker.HONOR), Maker.of("HUAWEI", "HONOR"))
        assertEquals(emptySet<Maker>(), Maker.of("Google", "google"))
    }

    @Test
    fun everyMakersKindsOfSystemAppsAreKnown() {
        // Each app SystemApps names is a maker's own, Android's own, Google's, one anyone can install, or one every phone has.
        for (r in SystemApps.ROLES) for (p in r.apps) {
            if (p.startsWith("com.google.") || p in setOf("com.android.chrome", "com.android.vending", "com.fitbit.FitbitMobile", "com.android.settings", "com.android.documentsui", "com.android.stk")) assertFalse(p, OtherMakers.only(p, emptySet()))
            else assertTrue(p, OtherMakers.only(p, emptySet()) || OtherMakers.elsewhere(p))
        }
    }
}

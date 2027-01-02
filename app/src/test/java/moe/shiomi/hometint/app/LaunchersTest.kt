// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app

import moe.shiomi.hometint.core.Keys
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which launcher HomeTint works with, and the stamps that ask the module in it to act. */
class LaunchersTest {
    @Test
    fun theHomeAppWhenSupportedElseAnInstalledOne() {
        assertEquals(Keys.PIXEL_LAUNCHER, Launchers.pick(Keys.PIXEL_LAUNCHER) { false })
        // (Another home app, or none: the first supported launcher that is installed, not one that isn't.)
        assertEquals(Keys.AOSP_LAUNCHER, Launchers.pick("com.example.home") { it == Keys.AOSP_LAUNCHER })
        assertEquals(Keys.PIXEL_LAUNCHER, Launchers.pick(null) { it != Keys.LAUNCHER })
        assertEquals(Keys.LAUNCHER, Launchers.pick(null) { true })
        // (Launchers hooked for icon packs alone.)
        assertEquals(Keys.SAMSUNG_LAUNCHER, Launchers.pick(Keys.SAMSUNG_LAUNCHER) { true })
        assertEquals(Keys.VIVO_LAUNCHER, Launchers.pick("com.example.home") { it == Keys.VIVO_LAUNCHER })
        // Nothing supported installed: the ColorOS launcher's name, which nothing answers to.
        assertEquals(Keys.LAUNCHER, Launchers.pick("com.example.home") { false })
    }

    @Test
    fun aHomeAppTheModuleDoesntWorkInTakesIconPacks() {
        (Keys.LAUNCHERS + Keys.PACK_LAUNCHERS).forEach { assertTrue(it, Launchers.hooksHome(it)) }
        assertFalse(Launchers.hooksHome("com.teslacoilsw.launcher"))
        // (The system asks which home app to use: no word on it yet.)
        assertTrue(Launchers.hooksHome(null))
    }

    @Test
    fun theBridgeAnswersOnAProviderAppsMayCall() {
        assertEquals("com.android.launcher.settings", Keys.bridgeAuthority(Keys.LAUNCHER))
        assertEquals(Keys.PIXEL_LAUNCHER + ".grid_control", Keys.bridgeAuthority(Keys.PIXEL_LAUNCHER))
        assertEquals("com.sec.android.app.launcher.grid_control", Keys.bridgeAuthority(Keys.SAMSUNG_LAUNCHER))
        assertEquals("com.bbk.launcher2.settings.LauncherTaskBarPreference.tile", Keys.bridgeAuthority(Keys.VIVO_LAUNCHER))
    }

    @Test
    fun launchersThatCanBeAskedToApplyAPack() {
        assertEquals("bitpit.launcher.APPLY_ICONS" to mapOf("packageName" to "a.pack"), Launchers.applying("bitpit.launcher", "a.pack"))
        // (Every build of Lawnchair answers the same action.)
        assertEquals("app.lawnchair.APPLY_ICONS", Launchers.applying("app.lawnchair.nightly", "a.pack")?.first)
        assertEquals("a.pack", Launchers.applying("com.teslacoilsw.launcher", "a.pack")?.second?.get("com.teslacoilsw.launcher.extra.ICON_THEME_PACKAGE"))
        assertEquals(null, Launchers.applying(Keys.LAUNCHER, "a.pack"))
    }

    @Test
    fun autoBlockerIsToldFromACancelledInstall() {
        assertTrue(Launchers.autoBlocked("INSTALL_FAILED_ABORTED: User rejected installing unknown source package"))
        assertTrue(Launchers.autoBlocked("INSTALL_FAILED_ABORTED: Self update is blocked by unknown source package"))
        assertFalse(Launchers.autoBlocked("INSTALL_FAILED_ABORTED: User rejected permissions"))
        assertFalse(Launchers.autoBlocked(""))
    }

    @Test
    fun restartOfferedWhereItDoesSomething() {
        fun offered(loaded: Boolean = true, asked: Boolean = false, hyperOs: Boolean = false, systemIcons: Boolean = false) =
            LauncherControl.offered(loaded, asked, hyperOs, systemIcons)
        assertTrue(offered())
        assertFalse(offered(asked = true))
        assertFalse(offered(loaded = false))
        // (ColorOS' icon files are written as root, with or without the module.)
        assertTrue(offered(loaded = false, systemIcons = true))
        // HyperOS' own launcher isn't the module's.
        assertFalse(offered(hyperOs = true))
        assertFalse(offered(hyperOs = true, systemIcons = true))
    }

    @Test
    fun theModuleDrawsAnUpdatedPackItself() {
        assertTrue(Launchers.redrawsPacks(Keys.LAUNCHER, loaded = true, chosen = false))
        assertTrue(Launchers.redrawsPacks(Keys.VIVO_LAUNCHER, loaded = true, chosen = false))
        assertFalse(Launchers.redrawsPacks(Keys.LAUNCHER, loaded = false, chosen = false))
        // One UI: the pack chosen in HomeTint, not a Theme Park theme.
        assertTrue(Launchers.redrawsPacks(Keys.SAMSUNG_LAUNCHER, loaded = true, chosen = true))
        assertFalse(Launchers.redrawsPacks(Keys.SAMSUNG_LAUNCHER, loaded = true, chosen = false))
    }

    @Test
    fun aRestartElsewhereCounts() {
        assertTrue(LauncherControl.anew(before = 100, now = 200))
        // (The module wasn't loaded there, and is now.)
        assertTrue(LauncherControl.anew(before = null, now = 200))
        assertFalse(LauncherControl.anew(before = 100, now = 100))
        assertFalse(LauncherControl.anew(before = 100, now = null))
        assertFalse(LauncherControl.anew(before = null, now = null))
    }

    @Test
    fun restartStampAlwaysGrows() {
        assertEquals(5_000L, LauncherControl.nextStamp(1_000, 5_000))
        // (The clock set back: still above the last one, which the launcher compares with.)
        assertEquals(9_001L, LauncherControl.nextStamp(9_000, 5_000))
        assertEquals(9_001L, LauncherControl.nextStamp(9_000, 9_000))
    }
}

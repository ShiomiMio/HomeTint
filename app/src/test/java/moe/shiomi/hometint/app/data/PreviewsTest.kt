// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which icon a preview shows for an app without a colour icon of HomeTint's, and how long the launcher's holds. */
class PreviewsTest {
    @Test
    fun theLaunchersIconOnlyWhereItIsTheAnswer() {
        // ColorOS, One UI, vivo: what the launcher made of the app's icon.
        assertTrue(Previews.fromLauncher(launcher3 = false, system = false, pack = false, colored = false))
        assertTrue(Previews.fromLauncher(launcher3 = false, system = true, pack = true, colored = false))
        // Launcher3 shows the app's own icon, or the pack's HomeTint draws there.
        assertFalse(Previews.fromLauncher(launcher3 = true, system = false, pack = false, colored = false))
        assertTrue(Previews.fromLauncher(launcher3 = true, system = false, pack = true, colored = false))
        assertFalse(Previews.fromLauncher(launcher3 = true, system = true, pack = true, colored = false))
        // Its picture is HomeTint's colour icon now: no answer to what the app has without it.
        assertFalse(Previews.fromLauncher(launcher3 = false, system = true, pack = false, colored = true))
        assertFalse(Previews.fromLauncher(launcher3 = true, system = false, pack = true, colored = true))
    }

    @Test
    fun theLaunchersIconIsAskedForAgain() {
        // Taken at 1000, no change and no page opened since: it stays.
        assertFalse(Previews.outdated(taken = 1000, now = 9000, opened = 500, settled = 0))
        assertTrue(Previews.outdated(taken = 1000, now = 9000, opened = 2000, settled = 0))
        // Right after a change: again once the launcher shows it, and only once.
        assertFalse(Previews.outdated(taken = 1000, now = 2000, opened = 500, settled = 3500))
        assertTrue(Previews.outdated(taken = 1000, now = 3500, opened = 500, settled = 3500))
        assertFalse(Previews.outdated(taken = 3500, now = 9000, opened = 500, settled = 3500))
    }
}

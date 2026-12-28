// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.hook

import org.junit.Assert.assertEquals
import org.junit.Test

/** On a new day Launcher3 is told of the apps whose icon changes with it, and of no other. */
class NewDayTest {
    @Test
    fun onlyTheAppsWhoseStateHasTheDay() {
        val given = mapOf("org.calendar" to "v1-d23", "org.clock" to "v1", "com.google.android.calendar" to "v1-d24")
        // (The last one: asked for again by the launcher itself since midnight.)
        val now = mapOf("org.calendar" to "v1-d24", "org.clock" to "v1", "com.google.android.calendar" to "v1-d24")
        assertEquals(listOf("org.calendar"), Launcher3Hooks.outdated(given) { now.getValue(it) })
        assertEquals(emptyList<String>(), Launcher3Hooks.outdated(now) { now.getValue(it) })
    }
}

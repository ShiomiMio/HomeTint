// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.ui

import moe.shiomi.hometint.app.data.LibIcon
import moe.shiomi.hometint.app.data.LibraryRef
import org.junit.Assert.assertEquals
import org.junit.Test

/** The icons the picker suggests for an app: from every library, each with the library it is from. */
class SuggestedIconsTest {
    private val libs = listOf("L1", "L2", "L3").map { LibraryRef(it, it, enabled = true, count = 1, matched = 1) }
    private val icons = mapOf(
        "L1" to listOf(LibIcon("a", "i1", "com.app"), LibIcon("b", "i2", "com.other"), LibIcon("a", "c1", "com.app", color = true)),
        "L2" to listOf(LibIcon("a", "i1", "com.app"), LibIcon("main", "i3", "com.app/.Main"), LibIcon("loose", "i5", null)),
        "L3" to listOf(LibIcon("a", "i4", "com.app")),
    )

    private fun suggested(color: Boolean) = suggestedIcons(libs, color, { icons.getValue(it) }) { it == "com.app" || it == "com.app/.Main" }
        .map { (lib, icon) -> lib.id to icon.file }

    @Test
    fun everyLibrarysIconOnceWithItsLibrary() {
        assertEquals(listOf("L1" to "i1", "L2" to "i3", "L3" to "i4"), suggested(color = false))
        assertEquals(listOf("L1" to "c1"), suggested(color = true))
    }

    @Test
    fun anIconOfTheSameKindComesFirst() {
        val phone = LibIcon("phone", "i9", "com.dialer")
        val found = suggestedIcons(libs, false, { icons.getValue(it) }, { lib -> phone.takeIf { lib.id == "L2" } }) { it == "com.app" }
        assertEquals(listOf("L1" to "i1", "L2" to "i9", "L3" to "i4"), found.map { (lib, icon) -> lib.id to icon.file })
    }
}

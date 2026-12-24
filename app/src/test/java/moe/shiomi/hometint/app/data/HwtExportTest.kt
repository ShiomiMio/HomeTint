// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

/** A library as a Huawei / Honor theme: which of its calendars' day icons the theme's one calendar gets. */
class HwtExportTest {
    private val google = "com.google.android.calendar/com.android.calendar.AllInOneActivity"

    private fun days(kind: Char, n: Int = PackExtras.DAYS) = List(n) { kind + "%040x".format(it) }

    private fun extras(color: Collection<String> = emptyList(), monet: Collection<String> = emptyList()) =
        PackExtras(calendars = color.associateWith { days('c') }, monoCalendars = monet.associateWith { days('i') })

    private fun target(x: PackExtras, color: Boolean = true, vararg installed: String) = HwtExport.dayIcons(x, color, installed::contains)?.first

    @Test
    fun theCalendarOfAThemeIsTheMakersFirstThenThisPhones() {
        assertEquals("com.huawei.calendar", target(extras(listOf(google, "com.coloros.calendar", "com.huawei.calendar")), installed = arrayOf("com.google.android.calendar")))
        assertEquals(google, target(extras(listOf("com.coloros.calendar", google)), installed = arrayOf("com.google.android.calendar")))
        assertEquals("com.coloros.calendar", target(extras(listOf("com.coloros.calendar", google))))
        // Day icons of an app that is no system calendar go nowhere.
        assertNull(target(extras(listOf("com.example.calendar", "com.android.deskclock"))))
        assertNull(target(extras()))
    }

    @Test
    fun monetDaysGoInOnlyWhereTheCalendarsIconIsMonet() {
        val both = extras(color = listOf(google), monet = listOf("com.android.calendar"))
        assertEquals(google to days('c'), HwtExport.dayIcons(both, color = false) { false })
        val monet = extras(monet = listOf(google))
        assertEquals(google to days('i'), HwtExport.dayIcons(monet, color = false) { false })
        assertNull(HwtExport.dayIcons(monet, color = true) { false })
    }

    @Test
    fun aCalendarWithoutAllDaysIsPassedOver() {
        val x = PackExtras(calendars = mapOf("com.android.calendar" to days('c', 30), google to days('c')))
        assertEquals(google, target(x))
    }

    /** A library too large for a theme is written no further than the theme has room for. */
    @Test
    fun aLibraryStopsAtTheRoomAThemeHas() {
        val out = java.io.ByteArrayOutputStream()
        val capped = HwtExport.Capped(out, 10)
        capped.write(ByteArray(9))
        capped.write(1)
        assertThrows(java.io.IOException::class.java) { capped.write(1) }
        assertThrows(java.io.IOException::class.java) { capped.write(ByteArray(3), 0, 3) }
        assertEquals(10, out.size())
    }
}

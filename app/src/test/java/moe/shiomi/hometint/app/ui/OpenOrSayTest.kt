// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.ui

import moe.shiomi.hometint.app.data.Failures
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A file picker the phone doesn't have is said on the page, rather than ending the app. */
class OpenOrSayTest {
    private val page = "test_page"

    private fun shown() = Failures.shown.filter { it.page == page }

    @After
    fun tearDown() = Failures.clear(page, "open")

    @Test
    fun whatCantBeOpenedIsSaidOnceUntilItCan() {
        repeat(2) { assertFalse(openOrSay(page) { error("no picker") }) }
        assertEquals(listOf("IllegalStateException: no picker"), shown().map { it.detail })
        var opened = false
        assertTrue(openOrSay(page) { opened = true })
        assertTrue(opened)
        assertTrue(shown().isEmpty())
    }
}

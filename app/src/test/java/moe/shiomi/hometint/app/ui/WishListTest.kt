// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.ui

import org.junit.Assert.assertEquals
import org.junit.Test

/** The wishes as a CSV file: whatever someone named an app stays one cell of text. */
class WishListTest {
    @Test
    fun everyNameIsOneCellOfText() {
        assertEquals("\uFEFFApp,Count\r\n\"A, \"\"B\"\"\",3\r\n'=1+1,1\r\n微信,2\r\n",
            csv(listOf(listOf("App", "Count"), listOf("A, \"B\"", "3"), listOf("=1+1", "1"), listOf("微信", "2"))))
    }
}

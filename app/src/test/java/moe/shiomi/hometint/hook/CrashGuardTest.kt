// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.hook

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CrashGuardTest {
    @Test
    fun runsWithoutTheModule() {
        assertFalse(CrashGuard.ranWithout(100, emptyList(), 0))
        assertFalse("the last run itself ended", CrashGuard.ranWithout(100, listOf(100), 0))
        assertTrue("another one ended after it", CrashGuard.ranWithout(100, listOf(200, 100), 0))
        assertFalse("the phone was started again", CrashGuard.ranWithout(100, emptyList(), 1))
        assertTrue("another one was there as the phone shut down", CrashGuard.ranWithout(100, listOf(100), 1))
        assertTrue("none noted for a whole start of the phone", CrashGuard.ranWithout(100, emptyList(), 2))
    }
}

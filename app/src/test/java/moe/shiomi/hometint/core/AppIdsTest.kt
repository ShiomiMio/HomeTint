// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Resource ids read from apps: an updated app is asked again (its ids may be others now). */
class AppIdsTest {
    @Test
    fun anUpdateIsReadAgain() {
        val ids = Resolver.AppIds()
        assertNull(ids.of("com.a", "/data/app/1/base.apk"))
        ids.put("com.a", "/data/app/1/base.apk", 0x7f010001)
        assertEquals(0x7f010001, ids.of("com.a", "/data/app/1/base.apk"))
        assertNull(ids.of("com.a", "/data/app/2/base.apk"))
        assertNull(ids.of("com.b", "/data/app/1/base.apk"))
        ids.put("com.a", "/data/app/2/base.apk", 0x7f020002)
        assertEquals(0x7f020002, ids.of("com.a", "/data/app/2/base.apk"))
        assertNull(ids.of("com.a", "/data/app/1/base.apk"))
        // (Where only the package is known: the install read last.)
        assertEquals(0x7f020002, ids.last("com.a"))
        assertNull(ids.last("com.b"))
    }

    @Test
    fun oneWithoutAnyIsRemembered() {
        val ids = Resolver.AppIds()
        assertFalse(ids.any())
        ids.put("com.a", null, 0)
        assertEquals(0, ids.of("com.a", null))
        assertFalse(ids.any())
        ids.put("com.b", "/data/app/1/base.apk", 1)
        assertTrue(ids.any())
    }
}

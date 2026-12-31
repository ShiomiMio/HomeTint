// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.hook

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** One UI's items on the home screen are told apart by their own component key, which equals that of the same app elsewhere. */
class MarksTest {
    private data class Key(val app: String)

    @Test
    fun marksOneObjectNotItsEqual() {
        val marks = Marks()
        val home = Key("clock")
        assertFalse(marks.has(home))
        marks.add(home)
        marks.add(home)
        assertTrue(marks.has(home))
        assertFalse(marks.has(Key("clock")))
        assertFalse(marks.has(null))
        assertTrue(marks.size() == 1)
    }

    @Test
    fun letsGoWithTheObject() {
        val marks = Marks()
        repeat(1000) { marks.add(Key("app $it")) }
        val last = Key("last")
        // (When the collector runs is its own business: asked for until it has.)
        var tries = 0
        while (marks.size() > 10 && tries++ < 50) {
            System.gc()
            Thread.sleep(20)
            marks.add(last)
        }
        assertTrue("${marks.size()} marks kept", marks.size() <= 10)
        assertTrue(marks.has(last))
    }
}

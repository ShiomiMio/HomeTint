// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import org.junit.After
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

/** What a page says next: an Undo offered there isn't taken away by work that ends meanwhile. */
class UiTasksTest {
    private val page = "1/make"

    private fun told() = UiTasks.Message({ "saved" })

    private fun undo() = UiTasks.Message({ "removed" }, action = 1)

    @After
    fun tearDown() = UiTasks.forget(page)

    @Test
    fun aMessageWaitsForTheActionBeforeIt() {
        val first = undo()
        val older = told()
        val last = told()
        UiTasks.say(page, first)
        UiTasks.say(page, older)
        UiTasks.say(page, last)
        assertSame(first, UiTasks.messages[page])
        UiTasks.said(page, first)
        assertSame(last, UiTasks.messages[page])
        UiTasks.said(page, last)
        assertNull(UiTasks.messages[page])
    }

    @Test
    fun aNewerActionTakesThePlaceAtOnce() {
        val first = undo()
        val second = undo()
        UiTasks.say(page, first)
        UiTasks.say(page, told())
        UiTasks.say(page, second)
        assertSame(second, UiTasks.messages[page])
        // (One replaced already isn't answered any more; what waited for it is over too.)
        UiTasks.said(page, first)
        assertSame(second, UiTasks.messages[page])
        UiTasks.said(page, second)
        assertNull(UiTasks.messages[page])
    }

    @Test
    fun aClosedPageSaysNothingMore() {
        UiTasks.say(page, undo())
        UiTasks.say(page, told())
        UiTasks.forget(page)
        assertNull(UiTasks.messages[page])
        val m = told()
        UiTasks.say(page, m)
        UiTasks.said(page, m)
        assertNull(UiTasks.messages[page])
    }
}

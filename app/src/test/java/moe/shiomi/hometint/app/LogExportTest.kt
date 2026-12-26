// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app

import moe.shiomi.hometint.app.data.AppRule
import moe.shiomi.hometint.app.data.Config
import moe.shiomi.hometint.app.data.Origin
import moe.shiomi.hometint.core.Rules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The log export runs a few commands: one that hangs is ended after its time, so the export can't hang with it. */
class LogExportTest {
    private val windows = System.getProperty("os.name").orEmpty().startsWith("Windows")

    @Test
    fun outputOfACommand() {
        val out = LogExport.runCommand(if (windows) listOf("cmd", "/c", "echo hello") else listOf("echo", "hello"), 10_000)
        assertTrue(out, out!!.trim() == "hello")
    }

    @Test
    fun aHangingCommandIsEnded() {
        val start = System.nanoTime()
        LogExport.runCommand(if (windows) listOf("ping", "-n", "30", "127.0.0.1") else listOf("sleep", "30"), 300)
        val ms = (System.nanoTime() - start) / 1_000_000
        assertTrue("took $ms ms", ms < 5_000)
    }

    /** A log is attached to public reports: what the user's own pictures are called stays on the phone. */
    @Test
    fun picturesHaveNoNames() {
        fun rule(kind: String) = AppRule(Rules.Kind.FILE, "0".repeat(40), null, 1f, Origin(kind, name = "$kind.png"))
        val c = Config(rules = listOf(Origin.KIND_IMAGE, Origin.KIND_MONO, Origin.KIND_PACK, Origin.KIND_LIBRARY).associateWith(::rule))
        val names = LogExport.withoutPictureNames(c).rules.mapValues { it.value.origin?.name }
        assertEquals(mapOf("image" to null, "mono" to null, "pack" to "pack.png", "library" to "library.png"), names)
    }

    @Test
    fun aCommandThatCannotStart() {
        assertNull(LogExport.runCommand(listOf("hometint-no-such-command"), 1_000))
    }
}

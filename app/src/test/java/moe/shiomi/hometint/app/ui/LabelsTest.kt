// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.ui

import java.io.File
import moe.shiomi.hometint.R
import moe.shiomi.hometint.app.Launchers
import moe.shiomi.hometint.app.TestContext
import moe.shiomi.hometint.core.Keys
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Names that belong to one maker's phones are only used there. */
class LabelsTest {
    private val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "iconpack").isDirectory }

    /** language folder -> its texts ("values-en-rGB" has only what differs). */
    private val texts = File(root, "app/src/main/res").listFiles().orEmpty()
        .filter { it.name.startsWith("values") && it.name != "values-en-rGB" && File(it, "strings.xml").isFile }
        .associate { folder ->
            folder.name to Regex("""<string name="([^"]+)"[^>]*>(.*?)</string>""", RegexOption.DOT_MATCHES_ALL)
                .findAll(File(folder, "strings.xml").readText()).associate { it.groupValues[1] to it.groupValues[2] }
        }

    @Test
    fun onlyColorOsHasArtPlus() {
        assertEquals(R.string.source_art, Labels.original(oplus = true))
        assertEquals(R.string.source_original, Labels.original(oplus = false))
        assertTrue(texts.size > 10)
        texts.forEach { (language, t) ->
            assertTrue(language, "ART+" in t.getValue("source_art"))
            assertFalse(language, "ART" in t.getValue("source_original"))
        }
    }

    @Test
    fun theLauncherIsNamedByThePhone() {
        // (Where each text has it: the first is what LSPosed answered in scope_failed.)
        texts.forEach { (language, t) ->
            assertTrue(language, "%1\$s" in t.getValue("status_inactive_body"))
            assertTrue(language, "%1\$s" in t.getValue("status_no_scope"))
            assertTrue(language, "%1\$s" in t.getValue("scope_failed") && "%2\$s" in t.getValue("scope_failed"))
        }
        // One that can't be asked for its label: its package.
        val ctx = TestContext()
        try {
            assertEquals(Keys.LAUNCHER, Launchers.label(ctx))
        } finally {
            ctx.delete()
        }
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.ui

import moe.shiomi.hometint.core.Resolver.Source
import moe.shiomi.hometint.core.Rules.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Which apps count as without a Monet icon by their source alone, and which are resolved for it. */
class MissingMonoTest {
    private fun told(source: Source, rule: Kind? = null, mask: Boolean = true) = MissingMono.told(source, rule) { mask }

    @Test
    fun theSourceTellsForMostApps() {
        assertEquals(true, told(Source.ORIGINAL))
        assertEquals(true, told(Source.ORIGINAL, Kind.NONE))
        assertEquals(false, told(Source.NATIVE))
        assertEquals(false, told(Source.SYSTEM, Kind.SYSTEM))
        assertEquals(false, told(Source.LIBRARY, Kind.AUTO))
    }

    @Test
    fun whatMayNotComeOutIsResolved() {
        assertNull(told(Source.GENERATED))
        assertNull(told(Source.GENERATED, Kind.GENERATED))
        assertNull(told(Source.LIBRARY, mask = false))
        for (s in listOf(Source.RULE_FILE, Source.RULE_PKG, Source.RULE_REDRAW)) assertNull(told(s))
    }

    @Test
    fun aChosenIconThatIsGoneIsResolvedWhateverStandsIn() {
        // (Its copy in a library is used even with the libraries off, which the source doesn't say.)
        for (rule in listOf(Kind.PKG, Kind.REDRAW, Kind.FILE)) for (s in Source.entries) assertNull(told(s, rule))
    }
}

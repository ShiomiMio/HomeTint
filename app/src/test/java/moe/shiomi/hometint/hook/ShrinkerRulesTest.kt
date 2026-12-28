// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.hook

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The hook looks up classes of the launcher by name. Those that HomeTint has too (Kotlin's, AndroidX's) must keep their
 * names in the release build: R8 writes a class's new name into Class.forName("…") as well, which then finds nothing in
 * the launcher. Debug builds and tests never show it, so the rules are compared with the source here.
 */
class ShrinkerRulesTest {
    @Test
    fun librariesTheHookFindsByNameKeepTheirNames() {
        val name = Regex("\"((?:kotlin|kotlinx|androidx)\\.[\\w.$]*[\\w$])\"")
        val used = File("src/main/java/moe/shiomi/hometint/hook").walk().filter { it.extension == "java" || it.extension == "kt" }
            .flatMap { f -> name.findAll(f.readText()).map { it.groupValues[1] } }
            .filter { runCatching { Class.forName(it, false, javaClass.classLoader) }.isSuccess }.toSortedSet()
        assertTrue(used.toString(), "kotlin.coroutines.Continuation" in used)
        val kept = Regex("^-keepnames class (\\S+) \\{ \\*; \\}$", RegexOption.MULTILINE)
            .findAll(File("proguard-lsposed.pro").readText()).map { it.groupValues[1] }.toSet()
        assertEquals(emptySet<String>(), used - kept)
    }
}

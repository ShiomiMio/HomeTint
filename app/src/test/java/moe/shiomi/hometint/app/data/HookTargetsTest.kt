// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * tools/hook_precheck.py checks the launcher against tools/hook_targets.json, so that list has to name everything the
 * hook code looks up: a class or member added to the hooks and not to the list would pass the check unchecked. This
 * fails when the hook code names a launcher class, or looks up a member, that the list doesn't mention.
 */
class HookTargetsTest {
    private val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "tools/hook_targets.json").isFile }

    @Test
    fun everyLookupIsInTheTargetList() {
        val targets = File(root, "tools/hook_targets.json").readText()
        val source = File(root, "app/src/main/java/moe/shiomi/hometint/hook").listFiles().orEmpty()
            .filter { it.extension == "java" }.joinToString("\n") { it.readText() }
        // Launcher classes: package names under com.android.launcher(3), ending in a capitalised class name (not the
        // preference file names that share the prefix).
        val classes = Regex(""""(com\.android\.launcher3?(?:\.[a-z]\w*)*\.[A-Z][\w$]*)"""").findAll(source).map { it.groupValues[1] }.toSet()
        // Members: the name given to Ref's lookups (the class argument may hold one call's parentheses).
        val members = Regex("""Ref\.(?:declared|firstParam|method|get|set|call)\([^,()]*(?:\([^()]*\))?[^,()]*,\s*"(\w+)"""")
            .findAll(source).map { it.groupValues[1] }.toSet() - FRAMEWORK
        assertTrue("the hooks found nothing to compare (pattern out of date?)", classes.size > 10 && members.size > 20)
        val missing = (classes + members).filter { "\"$it\"" !in targets }
        assertTrue("in the hook code but not in tools/hook_targets.json: $missing", missing.isEmpty())
    }

    private companion object {
        /** Android's own API that the hooks call (not in the launcher APK, so not in the list). */
        val FRAMEWORK = setOf(
            "getMonochrome", // AdaptiveIconDrawable, API 33+
            "getHistoricalProcessExitReasons", "getReason", "getTimestamp", "getList", // the crash guard's exit reasons
            "getOplusExtraConfiguration", // ColorOS' Configuration
            "onVisibilityAggregated", // View
            "mActivities", // ActivityThread
            "registerReceiverForAllUsers", // Context, in system_server
            "getAppStandbyBucket", // UsageStatsManager, of another app (in system_server)
        )
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import moe.shiomi.hometint.BuildConfig
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

/**
 * HyperOsIcons' root scripts, run by a shell on this computer in a folder that stands for the applied theme's, with
 * Android's own commands made up (skipped where there is no shell).
 */
class HyperOsScriptsTest {
    private lateinit var dir: File
    private val theme get() = File(dir, "theme")
    private val icons get() = File(theme, "icons")
    private val state get() = File(theme, ".runtime/hometint")
    private val setting get() = File(dir, "is_default_icon")
    private val calls get() = File(dir, "calls").takeIf { it.exists() }?.readLines().orEmpty()

    @Before
    fun setUp() {
        assumeTrue(SHELL != null)
        dir = kotlin.io.path.createTempDirectory("hyperos-sh").toFile()
        theme.mkdirs()
        File(dir, "base.apk").writeText("apk")
        File(dir, "front").writeText("com.miui.home")
    }

    @After
    fun tearDown() {
        if (::dir.isInitialized) dir.deleteRecursively()
    }

    private val path get() = dir.path.replace('\\', '/')

    /** Android's commands: the setting in a file, what is in front in another, and what was called noted. */
    private val android get() = $$"""
        D='$$path'
        settings() { case "$1" in
          get) cat "$D/is_default_icon" 2>/dev/null || echo null;;
          put) echo "$4" > "$D/is_default_icon";;
          delete) rm -f "$D/is_default_icon";;
        esac; }
        dumpsys() { case "$2" in
          get) if [ -f "$D/off" ]; then echo false; else echo true; fi;;
          top-resumed) echo "ACTIVITY MANAGER TOP-RESUMED (dumpsys activity top-resumed)"
            echo "packageName=$(cat "$D/front") processName=x"; echo "launchedFromUid=1000 launchedFromPackage=com.other";;
        esac; }
        app_process() { echo "refresh" >> "$D/calls"; echo HOMETINT_THEME_REFRESHED; }
        am() { :; }
        fsync() { [ ! -f "$D/nofsync" ] || return 127
          for f in "$@"; do [ -e "$f" ] || return 1; echo "flush ${f#"$D/theme/"}" >> "$D/calls"; done; }
        sync() { echo sync >> "$D/calls"; }
        chown() { :; }
        chcon() { :; }
        chmod() { :; }
        stat() { echo 0:0; }
        # (A round of waiting: a tenth of a second, and after some of them the front changes.)
        sleep() { command sleep 0.1; echo "wait" >> "$D/calls"
          if [ -f "$D/next" ] && [ "$(grep -c wait "$D/calls")" -ge 3 ]; then mv -f "$D/next" "$D/front"; fi; }
        getprop() { cat "$D/mod_device" 2>/dev/null || true; }
        cmd() { case "$2" in
          get) if [ -f "$D/op" ]; then echo "MIUIOP(10008): $(cat "$D/op"); rejectTime=+1h ago"; else echo "No operations."; fi;;
          set) echo "$5" > "$D/op"; echo "$*" >> "$D/calls";;
        esac; }

    """.trimIndent() + "\n"

    /** [script]'s exit code and what it printed. */
    private fun exec(script: String): Pair<Int, List<String>> {
        val p = ProcessBuilder(SHELL!!).redirectError(File(dir, "err")).start()
        p.outputStream.use { it.write((android + script.replace("/data/system/theme", "$path/theme") + "\nexit\n").toByteArray()) }
        val out = p.inputStream.bufferedReader().readLines()
        assertTrue(p.waitFor(60, TimeUnit.SECONDS))
        return p.exitValue() to out
    }

    private fun sh(script: String): List<String> {
        val (code, out) = exec(script)
        assertEquals(File(dir, "err").readText(), 0, code)
        return out
    }

    private fun run(body: String) = sh(HyperOsIcons.script(body, "$path/base.apk", "com.miui.home"))

    private fun install(content: String): List<String> {
        val made = File(dir, "made").apply { writeText(content) }
        File(dir, "apps").writeText("com.a\ncom.$content\n")
        return run(HyperOsIcons.INSTALL.replace("@NEW@", "$path/${made.name}").replace("@APPS@", "$path/apps")
            .replace("@EXPECT@", icons.takeIf { it.exists() }?.let(::sum) ?: "-"))
    }

    /** What stands for a file [merge][HyperOsIcons.merge] made: its last entry's name at the end. */
    private fun ours(what: String) = "$what \u0000\u0000${HyperOsIcons.MARK}\u0000 the end\n"

    private fun read() = sh(HyperOsIcons.READ_STATE)

    private fun sum(f: File) = MessageDigest.getInstance("SHA-256").digest(f.readBytes()).joinToString("") { "%02x".format(it) }

    private fun refreshes() = calls.count { it == "refresh" }

    private fun until(what: String, met: () -> Boolean) {
        val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(60)
        while (!met()) {
            assertTrue("$what: $calls", System.nanoTime() < end)
            Thread.sleep(50)
        }
    }

    @Test
    fun iconsGoInAndTheThemesComeBack() {
        icons.writeText("theme's")
        setting.writeText("0")
        assertTrue("installed" in install("ours"))
        assertEquals("ours", icons.readText())
        assertEquals("theme's", File(state, "icons.orig").readText())
        assertEquals(sum(icons), File(state, "icons.sha256").readText().trim())
        assertEquals("1", setting.readText().trim())
        assertTrue("installed" in install("ours, later"))
        assertEquals("theme's", File(state, "icons.orig").readText())
        assertTrue("restored" in run(HyperOsIcons.RESTORE))
        assertEquals("theme's", icons.readText())
        assertEquals("0", setting.readText().trim())
        assertFalse(state.exists())
        assertEquals(3, refreshes())
        assertEquals(listOf("nothing"), run(HyperOsIcons.RESTORE))
    }

    /** The module reads there which apps HomeTint knows (SystemNewApps): with the same icons as before too. */
    @Test
    fun theAppsLookedAtAreWrittenDown() {
        val apps = File(state, "apps")
        install("one")
        assertEquals("com.a\ncom.one\n", apps.readText())
        apps.writeText("com.a\n")
        assertTrue("same" in install("one"))
        assertEquals("com.a\ncom.one\n", apps.readText())
        run(HyperOsIcons.RESTORE)
        assertFalse(apps.exists())
    }

    @Test
    fun withoutAThemeBeforeNothingIsLeft() {
        install("ours")
        run(HyperOsIcons.RESTORE)
        assertFalse(icons.exists())
        assertFalse(setting.exists())
        assertFalse(state.exists())
    }

    /** The system's check for rights deletes the file and nothing else: the user's theme had icons, which are only here. */
    @Test
    fun iconsTheSystemTookAwayGiveWayToTheThemesOwn() {
        icons.writeText("theme's")
        setting.writeText("1")
        install("ours")
        assertTrue(icons.delete())
        run(HyperOsIcons.RESTORE)
        assertEquals("theme's", icons.readText())
        assertEquals("1", setting.readText().trim())
        assertFalse(state.exists())
        // (Nothing was there before: the launcher's setting goes back.)
        icons.delete()
        setting.delete()
        install("ours")
        assertTrue(icons.delete())
        run(HyperOsIcons.RESTORE)
        assertFalse(icons.exists() || setting.exists() || state.exists())
    }

    /** The theme app deletes the former theme's files and sets the launcher's setting to 0 for one without icons. */
    @Test
    fun anotherThemeStaysAsItIs() {
        icons.writeText("theme's")
        setting.writeText("1")
        install("ours")
        assertTrue(icons.delete())
        setting.writeText("0")
        run(HyperOsIcons.RESTORE)
        assertFalse(icons.exists())
        assertEquals("0", setting.readText().trim())
        assertFalse(state.exists())
        // One with icons of its own.
        icons.writeText("theme's")
        install("ours")
        icons.writeText("another's")
        val told = refreshes()
        run(HyperOsIcons.RESTORE)
        assertEquals("another's", icons.readText())
        assertEquals("1", setting.readText().trim())
        assertFalse(state.exists())
        assertEquals(told, refreshes())
    }

    @Test
    fun theFormerIconsStayWhenTheyCantBePutBack() {
        icons.writeText("theme's")
        install("ours")
        assertTrue(exec("mv() { return 1; }\n" + HyperOsIcons.script(HyperOsIcons.RESTORE, "", "")).first != 0)
        assertEquals("theme's", File(state, "icons.orig").readText())
        assertTrue(File(state, "icons.sha256").exists())
    }

    /** A power cut soon after a write left files empty, up to 1.1.0-beta.4: the record, what was there before, or both. */
    @Test
    fun iconsWithHomeTintsMarkAreItsOwnWithoutARecord() {
        fun lost(vararg files: String) {
            icons.writeText("theme's")
            setting.writeText("1")
            install(ours("a"))
            assertTrue("found=0" in read())
            for (f in files) File(state, f).writeText("")
        }
        lost("icons.sha256", "default_icon")
        assertTrue(read().containsAll(listOf("found=1", "cur=${sum(icons)}", "mine=${sum(icons)}")))
        run(HyperOsIcons.RESTORE)
        assertEquals("theme's", icons.readText())
        assertEquals("1", setting.readText().trim())
        assertFalse(state.exists())
        // Written again: the record is back, the theme's icons still kept.
        lost("icons.sha256")
        install(ours("b"))
        assertEquals("theme's", File(state, "icons.orig").readText())
        assertEquals(sum(icons), File(state, "icons.sha256").readText().trim())
        assertTrue("found=0" in read())
        // Damaged icons, not the recorded ones any more.
        icons.writeText(ours("?"))
        assertTrue("found=1" in read())
        // The theme's icons lost too: the system's own are what is left.
        lost("icons.sha256", "default_icon", "icons.orig")
        run(HyperOsIcons.RESTORE)
        assertFalse(icons.exists() || setting.exists() || state.exists())
    }

    /** What 1.1.0-beta.4 did after that: nothing of its record left, and at the next switch-on its own icons kept as the theme's. */
    @Test
    fun homeTintsOwnIconsAreNoTheme() {
        icons.writeText(ours("a"))
        assertTrue("found=1" in read())
        install(ours("b"))
        assertFalse(File(state, "icons.orig").exists())
        assertEquals(sum(icons), File(state, "icons.sha256").readText().trim())
        File(state, "icons.orig").writeText(ours("a"))
        run(HyperOsIcons.RESTORE)
        assertFalse(icons.exists() || state.exists())
        // Without its folder a theme's icons are nobody's business.
        icons.writeText("theme's")
        assertEquals(listOf("nothing"), run(HyperOsIcons.RESTORE))
        assertEquals("theme's", icons.readText())
    }

    /** Record lost, and the icons taken away by the system for that. */
    @Test
    fun theThemesIconsComeBackWithoutRecordAndIcons() {
        icons.writeText("theme's")
        setting.writeText("1")
        install(ours("a"))
        File(state, "icons.sha256").writeText("")
        assertTrue(icons.delete())
        run(HyperOsIcons.RESTORE)
        assertEquals("theme's", icons.readText())
        assertFalse(state.exists())
    }

    @Test
    fun eachStepIsOnTheDiskBeforeTheNext() {
        icons.writeText("theme's")
        val made = File(dir, "made").apply { writeText(ours("a")) }
        val moves = "mv() { echo \"mv \${2##*/} \${3##*/}\" >> \"\$D/calls\"; command mv \"\$@\"; }\n"
        val script = HyperOsIcons.script(HyperOsIcons.INSTALL, "$path/base.apk", "com.miui.home")
        File(dir, "apps").writeText("com.a\n")
        sh(moves + script.replace("@NEW@", "$path/${made.name}").replace("@APPS@", "$path/apps").replace("@EXPECT@", sum(icons)))
        fun at(call: String) = calls.indexOf(call).also { assertTrue("$call: $calls", it >= 0) }
        val s = ".runtime/hometint"
        assertTrue(at("flush $s/icons.orig") < at("mv icons.new icons"))
        assertTrue(at("flush $s/icons.new") < at("mv icons.new icons"))
        assertTrue(at("flush $s/icons.sha256.new") < at("mv icons.new icons"))
        assertTrue(at("mv icons.new icons") < at("mv icons.sha256.new icons.sha256"))
        assertEquals("flush $s", calls[at("mv icons.sha256.new icons.sha256") + 1])
        assertFalse("sync" in calls)
        // Where there is no fsync, everything is; and nothing fails.
        File(dir, "nofsync").writeText("")
        assertTrue("installed" in install(ours("b")))
        assertTrue("sync" in calls)
    }

    @Test
    fun theSameIconsTellNoApp() {
        install("ours")
        assertEquals(1, refreshes())
        setting.writeText("0")
        val out = install("ours")
        assertTrue("installed" in out && "same" in out)
        assertEquals(1, refreshes())
        assertEquals("1", setting.readText().trim())
        assertFalse(File(state, "icons.new").exists())
    }

    @Test
    fun anAppInFrontIsntBuiltAnew() {
        val front = File(dir, "front")
        front.writeText("com.example.game")
        File(dir, "next").writeText("com.miui.home")
        val out = install("ours")
        assertTrue("installed" in out && "later" in out)
        assertEquals("ours", icons.readText())
        until("home") { refreshes() == 1 }
        assertFalse(File(state, "refresh").exists())
        assertTrue(calls.indexOf("refresh") >= 3)
        // The screen off, HomeTint in front, or nothing to be told: at once.
        for (now in listOf(BuildConfig.APPLICATION_ID, "")) {
            front.writeText(now)
            assertFalse("later" in install("ours $now"))
        }
        front.writeText("com.example.game")
        File(dir, "off").writeText("")
        assertFalse("later" in install("ours, dark"))
        assertEquals(4, refreshes())
    }

    @Test
    fun aRunThatWaitsIsTakenOverAndDoneInTheEnd() {
        File(dir, "front").writeText("com.example.game")
        icons.writeText("theme's")
        // (One left by a run that ended with the phone, some rounds before its last.)
        state.mkdirs()
        File(state, "refresh").writeText("225 1\n")
        assertTrue("due=1" in sh(HyperOsIcons.READ_STATE))
        assertTrue("later" in install("ours"))
        assertTrue("later" in run(HyperOsIcons.REFRESH))
        until("the last round") { refreshes() > 0 }
        until("the record") { !File(state, "refresh").exists() }
        Thread.sleep(500)
        assertEquals(1, refreshes())
        assertFalse("due=1" in sh(HyperOsIcons.READ_STATE))
        // Off while a run waits: that one ends, and nothing of HomeTint's comes back.
        install("ours, dark")
        run(HyperOsIcons.RESTORE)
        assertEquals("theme's", icons.readText())
        Thread.sleep(1_000)
        assertEquals(2, refreshes())
        assertFalse(state.exists())
    }

    @Test
    fun autostartIsAllowedAndPutBack() {
        val op = File(dir, "op")
        // Never asked about, or allowed already: nothing changed.
        assertEquals(listOf("autostart=allow"), sh(HyperOsIcons.ALLOW_AUTOSTART))
        op.writeText("allow")
        assertEquals(listOf("autostart=allow"), sh(HyperOsIcons.ALLOW_AUTOSTART))
        assertTrue(calls.isEmpty())
        assertEquals("", HyperOsIcons.autostartBack("allow"))
        assertEquals("", HyperOsIcons.autostartBack(null))
        for (was in listOf("ignore", "deny")) {
            op.writeText(was)
            assertEquals(listOf("autostart=$was"), sh(HyperOsIcons.ALLOW_AUTOSTART))
            assertEquals("allow", op.readText().trim())
            sh(HyperOsIcons.autostartBack(was))
            assertEquals(was, op.readText().trim())
        }
        assertTrue(calls.all { it.startsWith("appops set ${BuildConfig.APPLICATION_ID} 10008 ") })
        // (An international build needs none.)
        File(dir, "mod_device").writeText("name_global")
        assertEquals(listOf("autostart=allow"), sh(HyperOsIcons.ALLOW_AUTOSTART))
    }

    private companion object {
        /** A POSIX shell: the system's, or on Windows Git's. */
        val SHELL: String? = listOf("sh", "C:/Program Files/Git/bin/sh.exe").firstOrNull { bin ->
            runCatching {
                val p = ProcessBuilder(bin, "-c", "sha256sum </dev/null").redirectErrorStream(true).start()
                p.inputStream.readBytes().isNotEmpty() && p.waitFor() == 0
            }.getOrDefault(false)
        }
    }
}

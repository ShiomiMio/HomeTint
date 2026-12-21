// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Bitmap
import android.util.Log
import androidx.annotation.WorkerThread
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import moe.shiomi.hometint.BuildConfig
import moe.shiomi.hometint.app.Edition
import moe.shiomi.hometint.app.Root
import moe.shiomi.hometint.app.ThemeRefresh
import moe.shiomi.hometint.app.Xposed
import moe.shiomi.hometint.core.Resolver
import moe.shiomi.hometint.format.LibraryZip

/**
 * HomeTint's icons on HyperOS, whose launcher reads no icon packs and runs no module: written as root as the applied
 * theme's icons, /data/system/theme/icons, which the launcher, Settings and every other app draw (miui framework:
 * ThemeResourcesSystem.getIcon reads "res/drawable[-sw720dp]-<density>/<name>.png" from it, IconCustomizer names an
 * app's icon "<package>.png", "<activity class>.png" or "<package>#<class>.png").
 *
 * Each app gets the icon HomeTint's own previews show for the home screen, drawn the same way (Previews): its Monet
 * icon, else its colour icon from a library or one chosen for it, in the mode the phone is in; an app with neither
 * keeps what the theme had. The rest of the theme that was applied (other apps' icons, its mask and look, its
 * calendars and clocks) is kept: HomeTint's pictures go into a copy of it, or of the built-in default theme.
 *
 * HyperOS puts the default theme back for a part without a rights file signed by Xiaomi; ThemeGuard (the module, in
 * system_server: LSPosed scope "system") answers that check for these icons only, so nothing is written until it runs.
 * What was there is kept in /data/system/theme/.runtime/hometint (a folder the check skips) and put back when the
 * switch goes off. Icons another theme put in place after HomeTint's are left alone: HomeTint stops until the switch is
 * turned off and on again.
 */
object HyperOsIcons {
    private const val TAG = "HomeTint"
    private const val THEME = "/data/system/theme"
    private const val ICONS = "$THEME/icons"
    private const val STATE = "$THEME/.runtime/hometint"
    private const val PREFS = "hyperos_icons"

    /** The entry that marks the icons as HomeTint's (the module's ThemeGuard.MARK). */
    const val MARK = "META-INF/hometint.properties"

    /** Pictures' side in px, in the density folder HyperOS themes use. */
    private const val SIZE = 256
    private const val FOLDER = "res/drawable-xxhdpi/"

    /** The theme's icon settings (IconCustomizer.loadIconConfig), and the most of it read. */
    private const val CONFIG = "transform_config.xml"
    private const val MAX_CONFIG = 1 shl 20
    private val STATIC_ONLY = listOf("SupportLayerIcon", "UseDynamicIcon")

    /** The built-in theme's icons, where nothing else was applied (the first that exists). */
    private val DEFAULTS = listOf("/system/media/theme/default/icons", "/product/media/theme/default/icons")

    /** The most a theme's icons may hold (bytes, entries) to be copied. */
    private const val MAX_BYTES = 100L shl 20

    /**
     * IconCustomizer's own names for some apps (its icon mapping, HyperOS 4): looked up before the app's own name, so
     * a picture under one of these would win over HomeTint's; HomeTint's goes under it too.
     */
    private val ALIASES = mapOf(
        "com.android.contacts.activities.TwelveKeyDialer" to "com.android.contacts.TwelveKeyDialer",
        "com.miui.weather2" to "com.miui.weather",
        "com.miui.gallery" to "com.android.gallery",
        "com.android.gallery3d" to "com.cooliris.media",
        "com.xiaomi.market" to "com.miui.supermarket",
        "com.wali.miui.networkassistant" to "com.android.monitor",
        "com.xiaomi.scanner" to "com.miui.barcodescanner",
        "com.miui.calculator" to "com.android.calculator2",
        "com.xiaomi.misettings" to "com.android.settings",
        "com.miui.themestore" to "com.android.thememanager",
        "com.miui.securitymanager" to "com.miui.securitycenter",
    )

    private val PKG = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+$")
    private val CLASS = Regex("^[A-Za-z0-9_.$]+$")
    private val SHA = Regex("^[0-9a-f]{64}$")
    /** A path safe inside single quotes in a script (an app's code lives in "/data/app/~~<base64>==/…"). */
    private val PATH = Regex("^/[A-Za-z0-9/._~=-]+$")

    enum class Problem { NO_ROOT, NO_SCOPE, THEME, FAILED }

    /** After the last run: null when the icons are in place (or the switch is off). */
    var problem by mutableStateOf<Problem?>(null)
        private set

    /** Whether this phone runs HyperOS / MIUI (its theme folder is checked as root when writing). */
    val supported: Boolean get() = SystemThemes.os == SystemThemes.Os.HYPEROS

    private val exec = Executors.newSingleThreadExecutor { Thread(it, "HomeTintHyperOs").apply { priority = Thread.MIN_PRIORITY } }
    private val pending = AtomicReference<Config?>()

    /** Brings the theme's icons in line with [c] (after a publish, a package change, a new day or colours). */
    fun request(ctx: Context, c: Config) {
        if (!Edition.MODULE || !supported) return
        val app = ctx.applicationContext
        pending.set(c)
        exec.execute {
            val next = pending.getAndSet(null) ?: return@execute
            runCatching { sync(app, next) }.onFailure {
                Log.w(TAG, "hyperos icons failed", it)
                problem = Problem.FAILED
            }
        }
    }

    /** [request] on the calling thread (background jobs), with the settings as they are now. */
    @WorkerThread
    fun syncNow(ctx: Context) {
        if (!Edition.MODULE || !supported || !Store.config.systemIcons && !prefs(ctx).getBoolean("written", false)) return
        // (A job may start the process: LSPosed's service binds within its first seconds, and tells whether ThemeGuard runs.)
        while (Xposed.waiting()) Thread.sleep(100)
        runCatching { sync(ctx.applicationContext, Store.config) }.onFailure {
            Log.w(TAG, "hyperos icons failed", it)
            problem = Problem.FAILED
        }
    }

    /** Asks LSPosed for ThemeGuard's scope, the system framework, when the module hasn't got it (it then needs a restart). */
    fun requestScope() {
        val s = Xposed.service ?: return
        if (runCatching { s.scope.any { it == "system" || it == "android" } }.getOrDefault(true)) return
        Xposed.requestScope(listOf("system")) { failure -> if (failure != null) Log.w(TAG, "system scope: $failure") }
    }

    /** Whether ThemeGuard runs: the module has scope "system" and is loaded in system_server (since the last start). */
    @WorkerThread
    fun guardRunning(): Boolean {
        val s = Xposed.service ?: return false
        return runCatching {
            s.scope.any { it == "system" || it == "android" } &&
                s.runningTargets.any { it.processName == "system" || it.processName == "system_server" || it.processName == "android" }
        }.getOrDefault(false)
    }

    // ---- the run ------------------------------------------------------------------------------------------------------

    private class State(val dir: Boolean, val current: String?, val mine: String?)

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    @WorkerThread
    @Synchronized
    private fun sync(ctx: Context, c: Config) {
        val prefs = prefs(ctx)
        if (!c.systemIcons) {
            prefs.edit { remove("yielded") }
            if (!prefs.getBoolean("written", false)) {
                problem = null
                return
            }
            val r = Root.run(script(RESTORE, ctx), timeoutMs = 60_000)
            if (r.output == null) {
                problem = if (r.denied) Problem.NO_ROOT else Problem.FAILED
                return
            }
            prefs.edit { remove("written"); remove("inputs") }
            problem = null
            return
        }
        if (prefs.getBoolean("yielded", false)) {
            problem = Problem.THEME
            return
        }
        val state = state() ?: return
        if (!state.dir) {
            problem = Problem.FAILED
            return
        }
        // Another theme's icons in place of HomeTint's: theirs stay, HomeTint stops (and forgets what it kept).
        if (state.mine != null && state.current != state.mine) {
            Root.run("rm -rf '$STATE'")
            prefs.edit { putBoolean("yielded", true); remove("written"); remove("inputs") }
            problem = Problem.THEME
            return
        }
        if (!guardRunning()) {
            problem = Problem.NO_SCOPE
            return
        }
        val inputs = inputs(ctx, c)
        if (state.mine != null && inputs == prefs.getString("inputs", null)) {
            problem = null
            return
        }
        val icons = render(ctx, c)
        prefs.edit { putBoolean("day_icons", Resolver.anyDayIcons()) }
        val dir = File(ctx.cacheDir, "hyperos").apply { deleteRecursively(); mkdirs() }
        try {
            val base = File(dir, "base")
            base.createNewFile()
            val copied = Root.run(script(COPY_BASE, ctx).replace("@BASE@", base.path).replace("@MINE@", state.mine ?: "-"))
            if (copied.output == null) {
                problem = if (copied.denied) Problem.NO_ROOT else Problem.FAILED
                return
            }
            val made = File(dir, "icons")
            merge(base.takeIf { it.length() > 0 }, icons, made)
            val r = Root.run(
                script(INSTALL, ctx).replace("@NEW@", made.path).replace("@EXPECT@", state.current ?: "-"),
                timeoutMs = 120_000,
            )
            val out = r.output
            when {
                out == null -> problem = if (r.denied) Problem.NO_ROOT else Problem.FAILED
                out.lineSequence().any { it == "changed" } -> problem = Problem.FAILED // (changed meanwhile: the next run)
                out.lineSequence().any { it == "installed" } -> {
                    prefs.edit { putBoolean("written", true); putString("inputs", inputs) }
                    if (out.lineSequence().none { it == ThemeRefresh.DONE }) Log.w(TAG, "hyperos icons: refresh: $out")
                    problem = null
                }
                else -> problem = Problem.FAILED
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    /** The icons' and HomeTint's record's checksums, or null (and [problem] set) when root can't answer. */
    @WorkerThread
    private fun state(): State? {
        val r = Root.run(
            $$"""
            [ -d $$THEME ] || { echo "dir=0"; exit 0; }
            echo "dir=1"
            cur=-
            [ -f $$ICONS ] && cur=$(sha256sum $$ICONS | cut -d' ' -f1) && echo "cur=$cur"
            $$FINISH_RECORD
            [ -f $$STATE/icons.sha256 ] && echo "mine=$(cat $$STATE/icons.sha256)"
            true
            """.trimIndent(),
        )
        val text = r.output ?: run {
            problem = if (r.denied) Problem.NO_ROOT else Problem.FAILED
            return null
        }
        fun value(key: String) = text.lineSequence().firstOrNull { it.startsWith("$key=") }?.substringAfter('=')?.trim()
        return State(value("dir") == "1", value("cur")?.takeIf(SHA::matches), value("mine")?.takeIf(SHA::matches))
    }

    /**
     * What the icons are made of, short of drawing them: the settings and what the libraries give, the apps (the
     * system's change counter), the mode, the system colours and, when the last icons had icons of the day, the day.
     */
    @WorkerThread
    private fun inputs(ctx: Context, c: Config): String {
        val dark = dark(ctx)
        val changes = runCatching { ctx.packageManager.getChangedPackages(0)?.sequenceNumber }.getOrNull() ?: 0
        val day = if (prefs(ctx).getBoolean("day_icons", false)) Resolver.day() else 0
        val text = listOf(
            BuildConfig.VERSION_CODE, c.toJson(), Store.libraryMap(c, null), Store.colorMap(c, null), changes, dark,
            Previews.colors(ctx, dark), day,
        ).joinToString("|")
        return MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }
    }

    private fun dark(ctx: Context) =
        ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES

    // ---- the pictures -------------------------------------------------------------------------------------------------

    /** Pictures by file name (no ".png"), and the names to take out of the theme that was there. */
    internal class Icons(val files: Map<String, ByteArray>, val replaced: Set<String>, val packages: Set<String>)

    @WorkerThread
    private fun render(ctx: Context, c: Config): Icons {
        val apps = Apps.load(ctx, refresh = true)
        val rules = Store.previewRules(c)
        val colors = Store.colorMap(c, null)
        val dark = dark(ctx)
        val pm = ctx.packageManager
        val pictures = LinkedHashMap<AppEntry, ByteArray>()
        for (e in apps) {
            if (!PKG.matches(e.pkg) || !CLASS.matches(e.component.className)) continue
            val b: Bitmap = runCatching {
                Previews.forApp(ctx, e, rules, SIZE, dark).bitmap
                    ?: if (hasColor(colors, e)) Previews.colorIcon(ctx, e, colors, SIZE, dark) else null
            }.getOrNull() ?: continue
            pictures[e] = Store.png(b)
        }
        return names(pictures.mapKeys { it.key.component.packageName to it.key.component.className }, apps.map { it.pkg to it.component.className }) { pkg ->
            runCatching { pm.getLaunchIntentForPackage(pkg)?.component?.className }.getOrNull()
        }.let { (files, replaced) ->
            Icons(files, replaced + aliasesReplaced(files.keys, pm), pictures.keys.mapTo(LinkedHashSet()) { it.pkg })
        }.withAliases(pm)
    }

    /** Whether [e] has a colour icon of its own in [colors] that can be read (else the theme's icon stays). */
    private fun hasColor(colors: Map<String, String>, e: AppEntry): Boolean {
        val spec = (colors[e.activityTarget] ?: colors[e.pkg])?.takeIf { it != "-" } ?: return false
        return Store.color(spec.substringBefore(':')) != null
    }

    /**
     * File names for [pictures] ((package, class) → PNG): an app's main entry ([main]'s class, else its first) under
     * "<package>", its other entries with a picture of their own under their class name ("<package>#<class>" when the
     * class isn't in the package). The second set: every name of those apps' entries ([all]), to take out of the theme.
     */
    internal fun names(
        pictures: Map<Pair<String, String>, ByteArray>,
        all: List<Pair<String, String>>,
        main: (String) -> String?,
    ): Pair<Map<String, ByteArray>, Set<String>> {
        val files = LinkedHashMap<String, ByteArray>()
        val replaced = LinkedHashSet<String>()
        for ((pkg, list) in pictures.entries.groupBy { it.key.first }) {
            val mainClass = main(pkg)
            val first = list.firstOrNull { it.key.second == mainClass } ?: list.first()
            files[pkg] = first.value
            replaced += pkg
            for (e in list) {
                if (e === first || e.value.contentEquals(first.value)) continue
                files[classFile(pkg, e.key.second)] = e.value
            }
            for ((p, cls) in all) if (p == pkg) replaced += classFile(pkg, cls)
        }
        return files to replaced
    }

    internal fun classFile(pkg: String, cls: String) = if (cls.startsWith("$pkg.")) cls else "$pkg#$cls"

    /** Alias names of [names] that are no app's own package: those the theme's own pictures are taken out of too. */
    private fun aliasesReplaced(names: Set<String>, pm: PackageManager): Set<String> =
        names.mapNotNullTo(LinkedHashSet()) { n -> ALIASES[n]?.takeIf { !installed(pm, it) } }

    private fun Icons.withAliases(pm: PackageManager): Icons {
        val more = LinkedHashMap(files)
        for ((n, b) in files) ALIASES[n]?.takeIf { it !in files && !installed(pm, it) }?.let { more[it] = b }
        return Icons(more, replaced, packages)
    }

    private fun installed(pm: PackageManager, pkg: String) = runCatching { pm.getApplicationInfo(pkg, 0); true }.getOrDefault(false)

    // ---- the theme file ---------------------------------------------------------------------------------------------

    /**
     * [base]'s entries (the icons that were applied, or none) but those [icons] replaces, then [icons]' pictures and
     * HomeTint's mark, written to [out]. Entries with a path that leaves the zip, and HomeTint's former mark, are dropped.
     */
    internal fun merge(base: File?, icons: Icons, out: File) {
        ZipOutputStream(out.outputStream().buffered()).use { z ->
            val written = HashSet<String>()
            if (base != null) ZipFile(base).use { zip ->
                var count = 0
                var total = 0L
                for (e in zip.entries()) {
                    if (++count > LibraryZip.MAX_ENTRIES) break
                    val name = e.name
                    if (name.startsWith("/") || name.contains('\\') || name.split('/').any { it == ".." } || name in written) continue
                    if (name == MARK || replaces(name, icons.replaced)) continue
                    if (e.isDirectory) {
                        z.putNextEntry(ZipEntry(name))
                        z.closeEntry()
                        written += name
                        continue
                    }
                    total += e.size.coerceAtLeast(0)
                    if (total > MAX_BYTES) throw java.io.IOException("theme too large")
                    z.putNextEntry(ZipEntry(name))
                    if (name == CONFIG) {
                        val text = zip.getInputStream(e).use { LibraryZip.readLimited(it, MAX_CONFIG) }
                            ?: throw java.io.IOException("transform_config.xml too large")
                        z.write(staticOnly(String(text, Charsets.UTF_8)).toByteArray(Charsets.UTF_8))
                    } else {
                        zip.getInputStream(e).use { it.copyTo(z) }
                    }
                    z.closeEntry()
                    written += name
                }
            }
            if (CONFIG !in written) {
                z.putNextEntry(ZipEntry(CONFIG))
                z.write(staticOnly("<IconTransform>\n</IconTransform>\n").toByteArray(Charsets.UTF_8))
                z.closeEntry()
            }
            for ((name, png) in icons.files) {
                val path = "$FOLDER$name.png"
                if (!written.add(path)) continue
                z.putNextEntry(ZipEntry(path))
                z.write(png)
                z.closeEntry()
            }
            z.putNextEntry(ZipEntry(MARK))
            z.write("made-by=HomeTint\nversion=${BuildConfig.VERSION_CODE}\n".toByteArray())
            z.closeEntry()
        }
    }

    /**
     * [config] (the theme's transform_config.xml) with its layered and live icons (the theme's dynamicicons: clocks,
     * calendars, weather) turned off: IconCustomizer takes those before the static pictures, so they would hide
     * HomeTint's. Its other settings (the mask, the redraw of other apps) stay.
     */
    internal fun staticOnly(config: String): String {
        // (An empty root written as one tag: opened, so settings can go in.)
        var out = config.replace(Regex("<IconTransform(\\s[^>]*)?/>")) { "<IconTransform${it.groupValues[1]}>\n</IconTransform>" }
        for (name in STATIC_ONLY) {
            // (IconCustomizer.loadIconConfig reads each Config's name, any case, in either quotes; written as one tag
            // or as a pair. A later one of the same name wins, so one added at the end does too.)
            val tag = Regex("<Config\\s+name\\s*=\\s*([\"'])$name\\1[^>]*?(/>|>\\s*</Config\\s*>)", RegexOption.IGNORE_CASE)
            val line = "<Config name=\"$name\" value=\"false\" />"
            out = if (tag.containsMatchIn(out)) tag.replace(out, Regex.escapeReplacement(line))
            else out.replaceFirst("</IconTransform>", "    $line\n</IconTransform>")
        }
        return out
    }

    /** Whether theme entry [name] is one of [replaced]'s pictures, in any density or screen-width folder. */
    internal fun replaces(name: String, replaced: Set<String>): Boolean {
        if (!name.startsWith("res/drawable") || !name.endsWith(".png")) return false
        val folder = name.substringBeforeLast('/')
        if (folder.contains('/') && folder.substringAfter("res/").contains('/')) return false
        return name.substringAfterLast('/').removeSuffix(".png") in replaced
    }

    // ---- root scripts -----------------------------------------------------------------------------------------------

    /**
     * [body] after the shared part: paths and the refresh, where @APK@ is this app's code (for app_process, checked to
     * be an installed app's base.apk). Only fixed text and checked paths go in.
     */
    private fun script(body: String, ctx: Context): String {
        val apk = ctx.applicationInfo.sourceDir.takeIf { PATH.matches(it) && it.startsWith("/data/app/") && it.endsWith("/base.apk") } ?: ""
        return (PRELUDE + body).replace("@APK@", apk)
    }

    /** An install stopped between putting the icons in place and recording them: the record finished ($cur known). */
    private const val FINISH_RECORD = $$"""p="$$STATE/icons.sha256.new"; [ -f "$p" ] && [ "$cur" = "$(cat "$p")" ] && mv -f "$p" "$$STATE/icons.sha256" || true"""

    private val PRELUDE = $$"""
        set -e
        T=$$THEME
        I=$$ICONS
        S=$$STATE
        [ -d "$T" ]
        cur=-
        [ -f "$I" ] && cur=$(sha256sum "$I" | cut -d' ' -f1)
        $$FINISH_RECORD
        mine=-
        [ -f "$S/icons.sha256" ] && mine=$(cat "$S/icons.sha256")
        label() { stat -c %C "$1" 2>/dev/null || ls -Zd "$1" | cut -d' ' -f1; }
        attrs() { # like the theme folder's own files
          chown "$(stat -c %u:%g "$T")" "$1"
          chmod "$2" "$1"
          chcon "$(label "$T")" "$1" 2>/dev/null || true
        }
        refresh() {
          apk='@APK@'
          if [ -n "$apk" ] && [ -f "$apk" ]; then
            CLASSPATH="$apk" app_process /system/bin moe.shiomi.hometint.app.ThemeRefresh 2>&1 | tail -n 3 || true
          fi
          am broadcast --user 0 -a miui.intent.action.ACTION_THEME_CHANGED >/dev/null 2>&1 || true
        }

    """.trimIndent() + "\n"

    /** The theme to put HomeTint's pictures into: the one before HomeTint's, the applied one, or the built-in one. */
    private val COPY_BASE = $$"""
        src=""
        if [ "$mine" != - ] && [ "$cur" = "$mine" ]; then
          [ -f "$S/icons.orig" ] && src="$S/icons.orig"
        elif [ -f "$I" ]; then
          src="$I"
        fi
        if [ -z "$src" ]; then
          for d in $${DEFAULTS.joinToString(" ")}; do [ -f "$d" ] && { src="$d"; break; }; done
        fi
        [ -n "$src" ] && cat "$src" > '@BASE@'
        echo "base=${src:--}"
    """.trimIndent() + "\n"

    /**
     * Puts the made icons in place when the applied ones are still those read before (@EXPECT@), keeping what was
     * there and the launcher's "default icon" setting the first time (the theme manager sets it to 1 for a theme's
     * icons; the launcher then leaves their shape as drawn).
     */
    private val INSTALL = $$"""
        [ "$cur" = '@EXPECT@' ] || { echo changed; exit 0; }
        if [ ! -d "$S" ]; then
          mkdir -p "$S"
          chown "$(stat -c %u:%g "$T")" "$T/.runtime" "$S" 2>/dev/null || true
          chcon "$(label "$T")" "$S" 2>/dev/null || true
        fi
        chmod 700 "$S"
        if [ "$mine" = - ]; then
          rm -f "$S/icons.orig" "$S/icons.none" "$S/default_icon"
          if [ -f "$I" ]; then cp -p "$I" "$S/icons.orig"; else : > "$S/icons.none"; fi
          v=$(settings get global is_default_icon 2>/dev/null || true)
          echo "${v:-null}" > "$S/default_icon"
        fi
        n="$S/icons.new"
        rm -f "$n"
        cat '@NEW@' > "$n"
        [ -s "$n" ]
        attrs "$n" 644
        sha256sum "$n" | cut -d' ' -f1 > "$S/icons.sha256.new"
        chmod 644 "$S/icons.sha256.new"
        # (The icons first, then their record: a run stopped in between is finished by the next one, which finds the
        # pending record matching the icons in place; see PRELUDE and state().)
        mv -f "$n" "$I"
        mv -f "$S/icons.sha256.new" "$S/icons.sha256"
        settings put global is_default_icon 1 >/dev/null 2>&1 || true
        echo installed
        refresh
    """.trimIndent() + "\n"

    /** Puts back what was there before HomeTint's icons, unless another theme's are in place by now. */
    private val RESTORE = $$"""
        if [ "$mine" = - ]; then echo nothing; exit 0; fi
        if [ "$cur" = "$mine" ]; then
          if [ -f "$S/icons.orig" ]; then
            mv -f "$S/icons.orig" "$I"
          elif [ -f "$S/icons.none" ]; then
            rm -f "$I"
          fi
          v=$(cat "$S/default_icon" 2>/dev/null || echo null)
          if [ "$v" = null ] || [ -z "$v" ]; then
            settings delete global is_default_icon >/dev/null 2>&1 || true
          else
            settings put global is_default_icon "$v" >/dev/null 2>&1 || true
          fi
        fi
        rm -rf "$S"
        echo restored
        refresh
    """.trimIndent() + "\n"
}

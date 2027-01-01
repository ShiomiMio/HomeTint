// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.LayerDrawable
import android.os.Process
import android.os.UserManager
import android.util.Log
import androidx.annotation.WorkerThread
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import androidx.core.graphics.createBitmap
import androidx.core.graphics.drawable.toDrawable
import androidx.core.graphics.scale
import java.io.File
import java.security.MessageDigest
import java.util.Calendar
import java.util.GregorianCalendar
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
import moe.shiomi.hometint.core.ColorLook
import moe.shiomi.hometint.core.IconRender
import moe.shiomi.hometint.core.Resolver
import moe.shiomi.hometint.core.Rules
import moe.shiomi.hometint.format.ImageHeader
import moe.shiomi.hometint.format.LibraryZip

/**
 * HomeTint's icons on HyperOS, whose launcher reads no icon packs and runs no module: written as root as the applied
 * theme's icons, /data/system/theme/icons, which the launcher, Settings and every other app draw (miui framework:
 * ThemeResourcesSystem.getIcon reads "res/drawable[-sw720dp]-<density>/<name>.png" from it, IconCustomizer names an
 * app's icon "<package>.png", "<activity class>.png" or "<package>#<class>.png").
 *
 * Each app gets the icon HomeTint's own previews show for the home screen, drawn the same way (Previews): its Monet
 * icon, else its colour icon from a library or one chosen for it, for light mode and, under "nightmode/", for dark
 * mode; an app with neither keeps what the theme had. The launcher (HyperOS 4) has no dark icons, it never reads
 * "nightmode/": in dark mode the dark pictures are the icons themselves, written again when the mode changes
 * (HyperOsIconsJob). A clock or calendar whose icon comes from a library that keeps
 * its layers or days (PackExtras) gets a live icon as the theme's own are made (HyperOsLive), and an app HomeTint draws
 * that has a live icon in the theme gets HomeTint's picture in its place. The rest of the theme that was applied (other
 * apps' icons and live icons, its mask and look) is kept: HomeTint's pictures go into a copy of it, or of the built-in
 * default theme.
 *
 * With an icon pack chosen in HomeTint (Config.launcherPack) the pack gives the icons, as it does on the launchers the
 * module draws packs on: all but those of apps with a colour icon of their own or a Monet icon set by hand (HyperOsPack).
 *
 * HyperOS puts the default theme back for a part without a rights file signed by Xiaomi; ThemeGuard (the module, in
 * system_server: LSPosed scope "system") answers that check for these icons only, so nothing is written until it runs.
 * What was there is kept in /data/system/theme/.runtime/hometint (a folder the check skips) and put back when the
 * switch goes off. Icons another theme put in place after HomeTint's are left alone: HomeTint stops until the switch is
 * turned off and on again.
 *
 * Telling the apps of new icons is a change of the phone's configuration that builds every app in front anew (a game or a
 * video starts over, a form half filled in is lost): the icons are written only when something they are made of changed,
 * the apps told only when the file did, and with an app in front once it no longer is ([PRELUDE]'s refresh_soon).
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
    internal const val SIZE = 256
    private const val FOLDER = "res/drawable-xxhdpi/"

    /** The theme's icon settings (IconCustomizer.loadIconConfig), and the most of it read. */
    private const val CONFIG = "transform_config.xml"
    private const val MAX_CONFIG = 1 shl 20

    /** Layered icons: with these on, IconCustomizer draws an app's own adaptive icon before a theme's flat picture. */
    private const val LAYERED = "SupportLayerIcon"

    /** Live icons, from the theme or the built-in dynamicicons. */
    private const val DYNAMIC = "UseDynamicIcon"

    /** A picture that is one layer of an icon ("res/drawable-xxhdpi/<name>/0.png"). */
    private val LAYER = Regex("[0-9]+\\.png")

    /** The same as a whole path: its folder, the icon's name and the layer's number (ThemeResourcesSystem.getIconBitmaps reads five). */
    private val LAYER_PATH = Regex("(res/drawable[^/]*)/([^/]+)/([0-4])\\.png")

    /** The densities of a theme's folders, best first, where one icon is in several. */
    private val DENSITIES = listOf("xxhdpi", "xxxhdpi", "xhdpi", "hdpi")

    /** Where a theme's pictures for dark mode are (ThemeResources' filter for night mode). */
    private const val NIGHT = "nightmode/"

    /** The built-in theme's icons, where nothing else was applied (the first that exists). */
    private val DEFAULTS = listOf("/system/media/theme/default/icons", "/product/media/theme/default/icons")

    /** The built-in theme's live icons (clocks, calendars, weather), where the applied theme has none of its own. */
    private val DEFAULT_LIVE = listOf("/system/media/theme/default/dynamicicons", "/product/media/theme/default/dynamicicons")

    /** How long an app in front puts off telling the apps of new icons: rounds of 15 seconds, an hour with the screen on. */
    private const val ROUNDS = 240

    /** HyperOS' Autostart permission, an app-op of Xiaomi's (AppOpsManager.OP_AUTO_START). */
    private const val AUTO_START = 10008

    /** Xiaomi's launchers: the usual one, and POCO's and the global builds'. */
    private val LAUNCHERS = listOf("com.miui.home", "com.mi.android.globallauncher")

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

    /** HomeTint's icons still in place with the switch off: the last run couldn't put the former ones back ([problem]: why). */
    var leftOver by mutableStateOf(false)
        private set

    /** Whether this phone runs HyperOS / MIUI (its theme folder is checked as root when writing). */
    val supported: Boolean get() = SystemThemes.os == SystemThemes.Os.HYPEROS

    private val exec = Executors.newSingleThreadExecutor { Thread(it, "HomeTintHyperOs").apply { priority = Thread.MIN_PRIORITY } }
    private val pending = AtomicReference<Config?>()

    /** Brings the theme's icons in line with [c] (after a publish, a package change, a new day or colours). */
    fun request(ctx: Context, c: Config) {
        if (!Edition.MODULE || !supported) return
        if (keepAsIs(c)) return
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

    /** HomeTint's icons once more, over the theme they gave way to ([Problem.THEME]): only when the user asks for it. */
    fun replaceTheme(ctx: Context) {
        if (!Edition.MODULE || !supported || keepAsIs(Store.config)) return
        val app = ctx.applicationContext
        // (As after turning the switch on: how it went shows once they are written, which takes seconds.)
        problem = null
        // (In turn with the runs, and asked for only then: one that waits would take this request and give way again.)
        exec.execute {
            prefs(app).edit { remove("yielded") }
            request(app, Store.config)
        }
    }

    /** Settings or libraries that can't be read name no icons: the theme keeps the ones it has until they can be again. */
    private fun keepAsIs(c: Config) = Store.configUnreadable || c.systemIcons && Store.cannotRead()

    /** Whether the theme has HomeTint's icons. */
    internal fun written(ctx: Context): Boolean = prefs(ctx).getBoolean("written", false)

    /** Whether some of them show the day, as written last. */
    internal fun dayIcons(ctx: Context): Boolean = prefs(ctx).getBoolean("day_icons", false)

    /** [request] on the calling thread (background jobs), with the settings as they are now. */
    @WorkerThread
    fun syncNow(ctx: Context) {
        if (!Edition.MODULE || !supported || !Store.config.systemIcons && !written(ctx)) return
        if (keepAsIs(Store.config)) return
        // (A job may start the process: LSPosed's service binds within its first seconds, and tells whether ThemeGuard runs.)
        while (Xposed.waiting()) Thread.sleep(100)
        runCatching { sync(ctx.applicationContext, Store.config) }.onFailure {
            Log.w(TAG, "hyperos icons failed", it)
            problem = Problem.FAILED
        }
    }

    /** Asks LSPosed for ThemeGuard's scope, the system framework, when the module hasn't got it (it then needs a restart). */
    fun requestScope(done: (String?) -> Unit) {
        if (Xposed.service == null || scoped()) return
        Xposed.requestScope(listOf("system")) { failure ->
            if (failure != null) Log.w(TAG, "system scope: $failure")
            done(failure)
        }
    }

    /** Whether the module has ThemeGuard's scope, the system framework (unknown: taken as in it). */
    @WorkerThread
    fun scoped(): Boolean {
        val s = Xposed.service ?: return false
        return runCatching { s.scope.any { it == "system" || it == "android" } }.getOrDefault(true)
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

    /**
     * [asDrawn]: the launcher's "default icon" setting is 1, as HomeTint set it (see [INSTALL]); [due]: the apps haven't
     * been told of the icons in place yet; [found]: the icons in place are HomeTint's, but not as its record has them
     * ([FIND]); [autostart]: what [ALLOW_AUTOSTART] found, when it ran.
     */
    private class State(
        val dir: Boolean, val current: String?, val mine: String?, val asDrawn: Boolean, val due: Boolean, val found: Boolean,
        val autostart: String?,
    )

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    @WorkerThread
    @Synchronized
    private fun sync(ctx: Context, c: Config) {
        val prefs = prefs(ctx)
        if (!c.systemIcons) {
            prefs.edit { remove("yielded") }
            if (!prefs.getBoolean("written", false) && leftBehind(ctx)) prefs.edit { putBoolean("written", true) }
            val written = prefs.getBoolean("written", false)
            val autostart = autostartBack(prefs.getString("autostart", null))
            if (written || autostart.isNotEmpty()) {
                val r = Root.run(autostart + script(RESTORE, ctx), timeoutMs = 60_000)
                if (r.output == null) {
                    problem = if (r.denied) Problem.NO_ROOT else Problem.FAILED
                    leftOver = written
                    return
                }
            }
            prefs.edit { remove("written"); remove("inputs"); remove("autostart") }
            problem = null
            leftOver = false
            return
        }
        leftOver = false
        if (prefs.getBoolean("yielded", false)) {
            if (!marked()) {
                problem = Problem.THEME
                return
            }
            // (HomeTint's own after all: up to 1.1.0-beta.4 a record lost in a power cut was taken for another theme.)
            prefs.edit { remove("yielded"); putBoolean("written", true) }
        }
        // (Autostart is allowed once each time the switch is turned on: turned off again by hand, it stays off.)
        val state = state(allowAutostart = !prefs.contains("autostart")) ?: return
        if (!state.dir) {
            problem = Problem.FAILED
            return
        }
        state.autostart?.let { prefs.edit { putString("autostart", it) } }
        // (Made again in any case: a power cut may have left them damaged.)
        if (state.found) prefs.edit(commit = true) { putBoolean("written", true); remove("inputs") }
        // Another theme's icons in place of HomeTint's, or the theme reset (which empties the folder, HomeTint's record
        // too): HomeTint stops (and forgets what it kept). The launcher's setting is the theme app's again; where the
        // icons were only taken away, what was there before is put back.
        if (state.current != state.mine && state.mine != null || state.mine == null && prefs.getBoolean("written", false)) {
            val r = Root.run(autostartBack(prefs.getString("autostart", null)) + script(RESTORE, ctx), timeoutMs = 60_000)
            // (Not done: the record stays, and with it the icons that were there before, for the next run.)
            if (r.output == null) {
                problem = if (r.denied) Problem.NO_ROOT else Problem.FAILED
                return
            }
            prefs.edit { putBoolean("yielded", true); remove("written"); remove("inputs"); remove("autostart") }
            problem = Problem.THEME
            return
        }
        if (!guardRunning()) {
            problem = Problem.NO_SCOPE
            return
        }
        val inputs = inputs(ctx, c)
        val last = inputs.hash(prefs.getBoolean("day_icons", false), prefs.getBoolean("mode_icons", false))
        if (state.mine != null && last == prefs.getString("inputs", null)) {
            // (The theme app sets it to 0 with every other part it applies, such as a font: its own record has no icons.)
            if (!state.asDrawn) Root.run("settings put global is_default_icon 1")
            // (The run that waited to tell the apps ended before it could, with a restart of the phone.)
            if (state.due) Root.run(script(REFRESH, ctx), timeoutMs = 60_000)
            problem = null
            return
        }
        val icons = render(ctx, c)
        val calendars = (icons.lives.values + icons.darkLives.values).any { it is HyperOsLive.Live.Calendar || it is HyperOsLive.Live.TextCalendar }
        val dayIcons = calendars || Resolver.anyDayIcons() || HyperOsPack.of(ctx, c)?.anyCalendar == true
        val modeIcons = icons.darks.isNotEmpty() || icons.darkLives.isNotEmpty()
        val dir = File(ctx.cacheDir, "hyperos").apply { deleteRecursively(); mkdirs() }
        try {
            val base = File(dir, "base")
            base.createNewFile()
            val dyn = File(dir, "dynamicicons")
            dyn.createNewFile()
            val builtIn = File(dir, "dynamicicons.default")
            builtIn.createNewFile()
            val copied = Root.run(
                script(COPY_BASE, ctx).replace("@BASE@", base.path).replace("@DYN@", dyn.path).replace("@BUILTIN@", builtIn.path).replace("@MINE@", state.mine ?: "-"),
            )
            if (copied.output == null) {
                problem = if (copied.denied) Problem.NO_ROOT else Problem.FAILED
                return
            }
            val made = File(dir, "icons")
            merge(base.takeIf { it.length() > 0 }, if (inputs.dark) icons.inDark() else icons, made, listOf(dyn, builtIn).filter { it.length() > 0 }, older(ctx))
            val apps = File(dir, "apps").apply { writeText(icons.packages.sorted().joinToString("") { "$it\n" }) }
            val r = Root.run(
                script(INSTALL, ctx).replace("@NEW@", made.path).replace("@APPS@", apps.path).replace("@EXPECT@", state.current ?: "-"),
                timeoutMs = 120_000,
            )
            val out = r.output
            when {
                out == null -> problem = if (r.denied) Problem.NO_ROOT else Problem.FAILED
                out.lineSequence().any { it == "changed" } -> problem = Problem.FAILED // (changed meanwhile: the next run)
                out.lineSequence().any { it == "installed" } -> {
                    prefs.edit {
                        putBoolean("written", true)
                        putBoolean("day_icons", dayIcons)
                        putBoolean("mode_icons", modeIcons)
                        putString("inputs", inputs.hash(dayIcons, modeIcons))
                    }
                    HyperOsIconsJob.followDays(ctx)
                    if (out.lineSequence().none { it == ThemeRefresh.DONE || it == "same" || it == "later" }) Log.w(TAG, "hyperos icons: refresh: $out")
                    problem = null
                }
                else -> problem = Problem.FAILED
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    private var looked = false

    /**
     * Whether the icons in place are HomeTint's although it has no memory of having written them: its data was cleared, or
     * it was installed anew. (Looked at once in a process, and by the phone's first user alone: the theme is every
     * user's, and the others' switch is their own.)
     */
    private fun leftBehind(ctx: Context): Boolean {
        if (looked) return false
        looked = true
        if (ctx.getSystemService(UserManager::class.java)?.isSystemUser != true) return false
        return marked()
    }

    /** Whether the icons in place carry HomeTint's mark. (Every app reads the theme's icons, so no root is asked for to find out.) */
    private fun marked(): Boolean = runCatching { ZipFile(ICONS).use { it.getEntry(MARK) != null } }.getOrDefault(false)

    /** The icons' and HomeTint's record's checksums, or null (and [problem] set) when root can't answer; with [allowAutostart], [ALLOW_AUTOSTART] too. */
    @WorkerThread
    private fun state(allowAutostart: Boolean): State? {
        val r = Root.run(READ_STATE + (if (allowAutostart) ALLOW_AUTOSTART else "") + "true\n")
        val text = r.output ?: run {
            problem = if (r.denied) Problem.NO_ROOT else Problem.FAILED
            return null
        }
        fun value(key: String) = text.lineSequence().firstOrNull { it.startsWith("$key=") }?.substringAfter('=')?.trim()
        return State(value("dir") == "1", value("cur")?.takeIf(SHA::matches), value("mine")?.takeIf(SHA::matches),
            value("drawn") == "1", value("due") == "1", value("found") == "1", value("autostart"))
    }

    /**
     * What the icons are made of, short of drawing them: the settings and what the libraries give, the apps ([appsText])
     * and the system colours of both modes ([text]), the day, and the mode the phone is in.
     */
    internal class Inputs(private val text: String, private val day: Int, val dark: Boolean) {
        /** Their checksum: with the day for icons of the day, with the mode for icons that aren't the same in both. */
        fun hash(dayIcons: Boolean, modeIcons: Boolean): String {
            val all = "$text|${if (dayIcons) day else 0}|${modeIcons && dark}"
            return MessageDigest.getInstance("SHA-256").digest(all.toByteArray()).joinToString("") { "%02x".format(it) }
        }
    }

    @WorkerThread
    private fun inputs(ctx: Context, c: Config): Inputs {
        val pm = ctx.packageManager
        val entries = ctx.getSystemService(LauncherApps::class.java).getActivityList(null, Process.myUserHandle()).map(::entry)
        val others = elsewhere(ctx, entries)
        // (Of an app this user hasn't got, the system tells neither: its file's path is another one with each update.)
        val paths = others.associate { it.componentName.packageName to it.applicationInfo.sourceDir }
        val apps = appsText(entries + others.map(::entry)) { pkg ->
            runCatching { pm.getPackageInfo(pkg, 0) }.getOrNull()?.let { "${it.longVersionCode} ${it.lastUpdateTime}" } ?: paths[pkg].orEmpty()
        }
        val text = listOf(
            HyperOsPack.of(ctx, c)?.state(), BuildConfig.VERSION_CODE, c.toJson(), Store.libraryMap(c, null), Store.colorMap(c, null), apps,
            Previews.colors(ctx, false), Previews.colors(ctx, true),
        ).joinToString("|")
        return Inputs(text, Resolver.day(), Previews.dark(ctx))
    }

    /**
     * The apps as far as their icons depend on them: the launcher's [entries] ((package, class)) and each app's [version].
     * (Not the system's change counter, getChangedPackages: it moves whenever any app switches a part of its own on or
     * off, and starts again at each start of the phone.)
     */
    internal fun appsText(entries: Collection<Pair<String, String>>, version: (String) -> String): String =
        entries.groupBy({ it.first }, { it.second }).toSortedMap().entries.joinToString("\n") { (pkg, classes) -> "$pkg ${version(pkg)} ${classes.sorted()}" }

    private fun entry(a: LauncherActivityInfo) = a.componentName.packageName to a.componentName.className

    /**
     * The launcher entries of this user's other profiles (a work profile's) that aren't among its [own]: the launcher asks
     * the theme for an app's icon without saying whose app it is (as Libraries.launcherActivities has them for the others).
     */
    private fun elsewhere(ctx: Context, own: List<Pair<String, String>>): List<LauncherActivityInfo> {
        val la = ctx.getSystemService(LauncherApps::class.java)
        val there = runCatching { la.profiles - Process.myUserHandle() }.getOrDefault(emptyList())
            .flatMap { user -> runCatching { la.getActivityList(null, user) }.getOrDefault(emptyList()) }
        return missing(own, there, ::entry)
    }

    /** Those of [there] whose [entry] isn't among [own], each once; Android's stand-in for an app without one is none. */
    internal fun <T> missing(own: List<Pair<String, String>>, there: List<T>, entry: (T) -> Pair<String, String>): List<T> {
        val seen = HashSet(own)
        return there.filter { entry(it).second != "android.app.AppDetailsActivity" && seen.add(entry(it)) }
    }

    /** The names of apps with a live icon in the theme's dynamicicons [file], and their forms. */
    private fun dynamicNames(file: File): Map<String, Set<HyperOsLive.Form>> =
        runCatching {
            ZipFile(file).use { zip -> HyperOsLive.named(zip.entries().asSequence().take(LibraryZip.MAX_ENTRIES).map { it.name }) }
        }.getOrElse {
            Log.w(TAG, "hyperos icons: dynamicicons unreadable", it)
            emptyMap()
        }

    // ---- the pictures -------------------------------------------------------------------------------------------------

    /**
     * Pictures by file name (no ".png"), the names to take out of the theme that was there, the apps looked at for them
     * (those without a picture too), the pictures for dark mode where they differ ("nightmode/"), and HomeTint's own live
     * icons (clocks and calendars) by name, for each mode.
     */
    internal class Icons(
        val files: Map<String, ByteArray>,
        val replaced: Set<String>,
        val packages: Set<String>,
        val darks: Map<String, ByteArray> = emptyMap(),
        val lives: Map<String, HyperOsLive.Live> = emptyMap(),
        val darkLives: Map<String, HyperOsLive.Live> = emptyMap(),
    ) {
        /** The icons as they are in dark mode, for both: what a launcher that knows no "nightmode/" is to show. */
        fun inDark() = Icons(files + darks, replaced, packages, lives = lives + darkLives)
    }

    /** An app's picture in one mode, and its live icon there (a clock's or calendar's), if it has one. */
    private class Drawn(val picture: ByteArray, val live: HyperOsLive.Live?)

    @WorkerThread
    private fun render(ctx: Context, c: Config): Icons {
        val here = Apps.load(ctx, refresh = true)
        val apps = here + elsewhere(ctx, here.map { it.pkg to it.component.className })
            .map { AppEntry(it.componentName, it.label.toString(), it.activityInfo, it) }
        val rules = Store.previewRules(c)
        val colors = Store.colorMap(c, null)
        val pm = ctx.packageManager
        val lives = LiveMaker(ctx, c, colors)
        val light = LinkedHashMap<Pair<String, String>, Drawn>()
        val dark = HashMap<Pair<String, String>, Drawn>()
        // Entries that are to keep the theme's icon.
        val kept = HashSet<Pair<String, String>>()
        for (e in apps) {
            if (!PKG.matches(e.pkg) || !CLASS.matches(e.component.className)) continue
            val key = e.component.packageName to e.component.className
            light[key] = runCatching { lives.drawn(e, rules, false) }.getOrNull() ?: run {
                if (from(rules.find(e.pkg, key.second)?.kind, colors[e.activityTarget] ?: colors[e.pkg]) == From.THEME) kept += key
                null
            } ?: continue
            runCatching { lives.drawn(e, rules, true, light[key]) }.getOrNull()?.let { dark[key] = it }
        }
        val own = apps.filter { it.info.icon != 0 && it.info.icon != it.info.applicationInfo.icon }
            .mapTo(HashSet()) { it.component.packageName to it.component.className }
        val (files, replaced, from) = names(light.mapValues { it.value.picture }, apps.map { it.pkg to it.component.className }, own, kept) { pkg ->
            runCatching { pm.getLaunchIntentForPackage(pkg)?.component?.className }.getOrNull()
        }
        val darks = LinkedHashMap<String, ByteArray>()
        val liveByName = LinkedHashMap<String, HyperOsLive.Live>()
        val darkLiveByName = LinkedHashMap<String, HyperOsLive.Live>()
        for ((name, key) in from) {
            light[key]?.live?.let { liveByName[name] = it }
            val d = dark[key] ?: continue
            if (!d.picture.contentEquals(files[name])) darks[name] = d.picture
            d.live?.let { darkLiveByName[name] = it }
        }
        val listed = apps.mapTo(HashSet()) { it.pkg }
        return Icons(
            files, replaced + aliasesReplaced(files.keys, listed), listed,
            darks, liveByName, darkLiveByName,
        ).withAliases(listed)
    }

    /** A clock's hand: its picture (the whole icon's size), whether it is the minute hand, and the angle it shows there. */
    internal class HandPicture(val picture: Bitmap, val minute: Boolean, val shown: Float)

    /** A clock as a live icon, and as a picture at the time its pictures show. */
    internal class ClockIcon(val live: HyperOsLive.Live.Clock, val whole: Bitmap)

    /** A clock of [face], its [hands] turning about ([px], [py]) and [top] over them, all [HyperOsLive.SIZE] a side. */
    internal fun clock(face: Bitmap, hands: List<HandPicture>, px: Float, py: Float, top: Bitmap?): ClockIcon {
        val still = face.copy(Bitmap.Config.ARGB_8888, true)
        for (h in hands) {
            Canvas(still).drawBitmap(h.picture, 0f, 0f, null)
        }
        top?.let { Canvas(still).drawBitmap(it, 0f, 0f, null) }
        val live = HyperOsLive.Live.Clock(
            Store.png(face), hands.map { HyperOsLive.Hand(Store.png(it.picture), it.minute, px, py, it.shown) },
            Store.png(still), top?.let { Store.png(it) },
        )
        return ClockIcon(live, still)
    }

    /**
     * Xiaomi's calendars: their own icon is a picture of one fixed day, and the built-in theme's live icons, which
     * HomeTint's icon takes the place of, write today's date (its dynamicicons, HyperOS 4).
     */
    private val CALENDARS = setOf("com.android.calendar", "com.xiaomi.calendar")

    /**
     * The Monet icon of one of [CALENDARS] when it would be made of that picture ([source]): the date and weekday the
     * launcher writes on a Monet plate, at the app's glyph size [scale]. Null for every other icon.
     */
    @WorkerThread
    internal fun monetCalendar(ctx: Context, e: AppEntry, source: Resolver.Source, size: Int, dark: Boolean, scale: Float): HyperOsLive.Live.TextCalendar? {
        if (source != Resolver.Source.GENERATED || !Edition.MODULE || !supported || e.pkg !in CALENDARS) return null
        val plate = Previews.plate(ctx, size) ?: return null
        val (bg, fg) = Previews.colors(ctx, dark)
        return textCalendar(IconRender.compose(plate, null, bg, fg), fg, fg, scale)
    }

    /**
     * A calendar of [background] on which the launcher writes the date and weekday in these colours, at [scale] times
     * the built-in theme's size; its still picture today's, drawn the same way.
     */
    internal fun textCalendar(background: Bitmap, date: Int, weekday: Int, scale: Float = 1f): HyperOsLive.Live.TextCalendar {
        val size = background.width
        val still = background.copy(Bitmap.Config.ARGB_8888, true)
        val c = Canvas(still)
        val texts = HyperOsLive.Texts(size.toFloat(), scale)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
            textAlign = Paint.Align.CENTER
        }
        fun draw(s: String, y: Float, textSize: Float, color: Int, width: Float) {
            p.textSize = textSize
            p.color = color
            val w = p.measureText(s)
            if (w > width) p.textSize *= width / w
            val m = p.fontMetrics
            c.drawText(s, size / 2f, y - (m.ascent + m.descent) / 2, p)
        }
        draw(Resolver.day().toString(), size / 2f + texts.dateDown, texts.dateSize, date, size.toFloat())
        draw(java.text.SimpleDateFormat("E", java.util.Locale.getDefault()).format(java.util.Date()),
            size / 2f - texts.weekdayUp, texts.weekdaySize, weekday, texts.weekdayWidth)
        return HyperOsLive.Live.TextCalendar(Store.png(background), date, weekday, Store.png(still), scale)
    }

    /**
     * Draws apps' pictures as HomeTint's previews show them for the home screen ([drawn]), and, for a clock or calendar
     * whose icon comes from a library that keeps one (PackExtras: a Monet or colour calendar's days, a clock's layers)
     * or an app with Monet icons for each day (Resolver.dayIcon), the live icon the launcher turns or swaps with the time.
     */
    private class LiveMaker(private val ctx: Context, private val c: Config, private val colors: Map<String, String>) {
        private val owners = Store.libraryOwners(c, null)
        private val colorOwners = IconPackBuild.colorOwners(c)
        // Apps whose icon is a library's under another target (a stand-in, one picked by hand): that target's live icon.
        private val monoSources = IconPackBuild.liveSources(c, color = false)
        private val colorSources = IconPackBuild.liveSources(c, color = true)
        private val extras = HashMap<String, PackExtras?>()
        private val pack = HyperOsPack.of(ctx, c)
        private val size = HyperOsLive.SIZE

        private fun extrasOf(lib: String) = extras.getOrPut(lib) { Store.packExtras(lib) }

        /** [e]'s icon; for dark mode after [light] mode's. */
        fun drawn(e: AppEntry, rules: Rules, dark: Boolean, light: Drawn? = null): Drawn? {
            val from = if (pack == null) From.MONET else from(rules.find(e.pkg, e.component.className)?.kind, colors[e.activityTarget] ?: colors[e.pkg])
            // (Null in dark mode for the same as in light.)
            if (from == From.PACK) return pack?.icon(e, dark)?.let { Drawn(Store.png(it.picture), it.live) }
            if (from == From.THEME) return null
            val r = if (from == From.COLOR) null else Previews.forApp(ctx, e, rules, SIZE, dark, launcher = false)
            val monet = r?.bitmap != null
            val picture = r?.bitmap ?: if (hasColor(colors, e)) Previews.colorIcon(ctx, e, colors, SIZE, dark, c = c) else null
            picture ?: return null
            // (A colour live icon without pictures for dark mode is the same in both: only light mode's is kept, dark mode reads it too.)
            // (Monet live icons at the app's glyph size, as its Monet icon: the global size times the app's own.)
            val glyphScale = rules.scale * (rules.find(e.pkg, e.component.className)?.scale ?: 1f)
            val live = runCatching { if (r != null && monet) monetLive(e, r.source, dark, glyphScale) else colorLive(e, dark) }
                .onFailure { Log.w(TAG, "hyperos live icon of ${e.pkg}", it) }.getOrNull()
            // (A calendar's picture is the day's, as its live icon shows it: in dark mode too where that is light mode's.)
            val shown = live ?: if (monet) null else light?.live
            val still = (shown as? HyperOsLive.Live.Calendar ?: shown as? HyperOsLive.Live.TextCalendar)?.still?.let { scaled(it) } ?: Store.png(picture)
            return Drawn(still, live)
        }

        private fun scaled(png: ByteArray): ByteArray {
            val b = BitmapFactory.decodeByteArray(png, 0, png.size) ?: return png
            return Store.png(b.scale(SIZE, SIZE))
        }

        private fun monetLive(e: AppEntry, source: Resolver.Source, dark: Boolean, s: Float): HyperOsLive.Live? {
            if (source == Resolver.Source.LIBRARY || source == Resolver.Source.RULE_FILE) {
                val (t, lib) = (monoSources[e.activityTarget] ?: monoSources[e.pkg])?.let { it.target to it.lib }
                    ?: listOf(e.activityTarget, e.pkg).takeIf { source == Resolver.Source.LIBRARY }
                        ?.firstNotNullOfOrNull { t -> owners[t]?.let { t to it.first } } ?: return null
                val x = extrasOf(lib) ?: return null
                x.monoCalendars[t]?.let { days -> return calendar(days.map { Store.mask(it) ?: return null }.map { themed(it, dark, s) ?: return null }) }
                x.clocks[t]?.let { return monetClock(it, dark, s) }
                return null
            }
            monetCalendar(ctx, e, source, size, dark, s)?.let { return it }
            // An app's own Monet icons for each day (as Google Calendar has them).
            if (source != Resolver.Source.NATIVE && source != Resolver.Source.SYSTEM) return null
            val pm = ctx.packageManager
            if (Resolver.dayIconsArray(pm, e.info) == 0) return null
            // (Each day's monochrome layer, as the app's Monet icon is its own icon's.)
            val days = (1..31).map { d -> Resolver.dayMono(pm, e.info, d)?.let { Previews.themed(ctx, sized(it, s), size, dark) } ?: return null }
            return calendar(days)
        }

        /** [e]'s colour live icon from its library; in dark mode ([dark]) null when it has nothing of its own for it (§2.12). */
        private fun colorLive(e: AppEntry, dark: Boolean): HyperOsLive.Live? {
            val (t, lib) = listOf(e.activityTarget, e.pkg).firstNotNullOfOrNull { t -> colorOwners[t]?.let { t to it } }
                ?.takeIf { (t, _) -> t !in colorSources }
                ?: (colorSources[e.activityTarget] ?: colorSources[e.pkg])?.let { it.target to it.lib } ?: return null
            val x = extrasOf(lib) ?: return null
            val shaped = (colors[e.activityTarget] ?: colors[e.pkg])?.split(':')?.getOrNull(1) == "system"
            x.calendars[t]?.let { light ->
                val days = if (dark) x.darkDays(light) ?: return null else light
                val fit = fit { light.mapNotNull(Store::color).let { it to it } }
                return calendar(days.map { Store.color(it) ?: return null }.map { colorPicture(it, shaped, fit) ?: return null })
            }
            x.clocks[t]?.let { k -> return colorClock(k, if (dark) x.darkLayers(k.layers) ?: return null else k.layers, shaped) }
            x.dateBackgrounds[t]?.let { bg ->
                if (dark && bg !in x.darks && x.calendarText?.dark == null) return null
                val text = if (dark) x.calendarText?.inDark else x.calendarText
                val image = Store.color(if (dark) x.darks[bg] ?: bg else bg) ?: return null
                val dressed = Previews.dressed(ctx, image, size, shaped, c, fit { listOf(Store.color(bg) ?: image).let { it to it } })
                return textCalendar(dressed?.picture ?: colorPicture(image, shaped, null) ?: return null,
                    text?.date ?: HyperOsLive.DATE_COLOR, text?.weekday ?: HyperOsLive.WEEKDAY_COLOR, dressed?.text ?: 1f)
            }
            return null
        }

        private fun calendar(days: List<Bitmap>): HyperOsLive.Live.Calendar? {
            if (days.size != 31) return null
            val pngs = days.map { Store.png(it) }
            return HyperOsLive.Live.Calendar(pngs, pngs[Resolver.day() - 1])
        }

        private fun themed(mask: Bitmap, dark: Boolean, s: Float) =
            Previews.themed(ctx, sized(mask.toDrawable(ctx.resources), s), size, dark)

        private fun sized(d: android.graphics.drawable.Drawable, s: Float) = Previews.sized(d, s)

        /**
         * How a live icon's pictures take the shape all colour icons are to have, from its backgrounds and all it shows in light
         * mode ([pictures]); dark mode's go the same way, so that the icon keeps its size. Null where none is set.
         */
        private fun fit(pictures: () -> Pair<List<Bitmap>, List<Bitmap>>): ColorLook.Fit? =
            if (Previews.oneShape(c)) pictures().let { (backgrounds, all) -> ColorLook.Fit.of(backgrounds, all) } else null

        private fun colorPicture(image: Bitmap, shaped: Boolean, fit: ColorLook.Fit?): Bitmap? =
            Previews.dressed(ctx, image, size, shaped, c, fit)?.picture ?: Previews.colorPicture(ctx, image, size, shaped, launcher = false)

        /** The angle a hand of [role] shows on a clock whose pictures show [k]'s time, or null for no hand drawn. */
        private fun shown(role: LibraryZip.ClockRole, k: PackExtras.Clock): Float? = when (role) {
            LibraryZip.ClockRole.HOUR -> k.hour * 30f + k.minute / 2f
            LibraryZip.ClockRole.MINUTE -> k.minute * 6f
            else -> null
        }

        private fun isHand(role: LibraryZip.ClockRole) =
            role == LibraryZip.ClockRole.HOUR || role == LibraryZip.ClockRole.MINUTE || role == LibraryZip.ClockRole.SECOND

        /** A Monet clock: its layers tinted as Monet icons are, the face on the plate, the hands turning about the middle. */
        private fun monetClock(k: PackExtras.Clock, dark: Boolean, s: Float): HyperOsLive.Live.Clock? {
            val layers = k.monoLayers.map { it.role to (Store.mask(it.file) ?: return null) }
            if (layers.none { shown(it.first, k) != null }) return null
            val (w, h) = layers.first().second.let { it.width to it.height }
            val (below, above) = split(layers, w, h, null)
            val face = themed(below, dark, s) ?: return null
            val fg = Previews.colors(ctx, dark).second
            // (What is above the hands tinted as they are, placed as the face's glyph.)
            val top = above?.let { a ->
                val glyph = IconRender.toAlpha8(IconRender.render(ctx, sized(a.toDrawable(ctx.resources), s), size)) ?: return null
                createBitmap(size, size).also { Canvas(it).drawBitmap(glyph, 0f, 0f, Paint(Paint.FILTER_BITMAP_FLAG).apply { color = fg }) }
            }
            val hands = layers.mapNotNull { (role, b) ->
                val angle = shown(role, k) ?: return@mapNotNull null
                val glyph = IconRender.toAlpha8(IconRender.render(ctx, sized(b.toDrawable(ctx.resources), s), size)) ?: return null
                val out = createBitmap(size, size)
                Canvas(out).drawBitmap(glyph, 0f, 0f, Paint(Paint.FILTER_BITMAP_FLAG).apply { color = fg })
                HandPicture(out, role == LibraryZip.ClockRole.MINUTE, angle)
            }
            return clock(face, hands, size / 2f, size / 2f, top).live
        }

        /**
         * A clock's [layers] that don't turn, drawn on a [w] × [h] canvas with [paint]: those under the first hand, and
         * those above it (null when there are none).
         */
        private fun split(layers: List<Pair<LibraryZip.ClockRole, Bitmap>>, w: Int, h: Int, paint: Paint?): Pair<Bitmap, Bitmap?> {
            val first = layers.indexOfFirst { isHand(it.first) }
            val below = createBitmap(w, h)
            var above: Bitmap? = null
            layers.forEachIndexed { i, (role, b) ->
                if (isHand(role)) return@forEachIndexed
                val on = if (first in 0..<i) above ?: createBitmap(w, h).also { above = it } else below
                Canvas(on).drawBitmap(b, null, Rect(0, 0, w, h), paint)
            }
            return below to above
        }

        private fun read(layers: List<PackExtras.ClockLayer>): List<Pair<LibraryZip.ClockRole, Bitmap>>? =
            layers.map { it.role to (Store.color(it.file) ?: return null) }

        /** Colour clock [k] with [drawn] as its layers (its own, or those for dark mode): the face drawn as the app's colour icon is, the hands placed the same way over it. */
        private fun colorClock(k: PackExtras.Clock, drawn: List<PackExtras.ClockLayer>, shaped: Boolean): HyperOsLive.Live.Clock? {
            val layers = read(drawn) ?: return null
            if (layers.none { shown(it.first, k) != null }) return null
            val (w, h) = layers.first().second.let { it.width to it.height }
            val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
            val (statics, above) = split(layers, w, h, paint)
            val fit = fit {
                val light = (if (drawn === k.layers) null else read(k.layers)) ?: layers
                val still = if (light === layers) statics else light.first().second.let { split(light, it.width, it.height, paint).first }
                // (The second hand isn't shown.)
                listOf(still) to light.filter { it.first != LibraryZip.ClockRole.SECOND }.map { it.second }
            }
            val dressed = Previews.dressed(ctx, statics, size, shaped, c, fit)
            val face = dressed?.picture ?: colorPicture(statics, shaped, null) ?: return null
            // (Where the face's picture went in the icon: the hands go the same way.)
            val at = dressed?.place ?: placeOf(statics, shaped) ?: return null
            val hands = layers.mapNotNull { (role, b) ->
                val angle = shown(role, k) ?: return@mapNotNull null
                val out = createBitmap(size, size)
                Canvas(out).drawBitmap(b, null, at, paint)
                HandPicture(out, role == LibraryZip.ClockRole.MINUTE, angle)
            }
            val top = above?.let { a ->
                createBitmap(size, size).also { out ->
                    val on = Canvas(out)
                    on.drawBitmap(a, null, at, paint)
                    // (Over the hands, but not out of the shape, which is the face's outline.)
                    if (dressed?.inShape == true) on.drawBitmap(face, 0f, 0f, Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) })
                }
            }
            return clock(face, hands, at.centerX(), at.centerY(), top).live
        }

        /** Where picture [b] goes in the icon as IconRender.renderColor puts it. */
        private fun placeOf(b: Bitmap, shaped: Boolean): RectF? {
            val plate = Previews.plate(ctx, size)
            val full = Rect(0, 0, b.width, b.height)
            val (src, dst) = when {
                shaped && plate != null && plate.width == size -> IconRender.opaqueSquare(b) to IconRender.alphaBounds(plate, 128)
                shaped -> full to Rect(0, 0, size, size)
                else -> full to (plate?.let { IconRender.opaqueSquare(it) } ?: Rect(0, 0, size, size))
            }
            if (src.width() <= 0 || src.height() <= 0) return null
            val sx = dst.width().toFloat() / src.width()
            val sy = dst.height().toFloat() / src.height()
            val left = dst.left - src.left * sx
            val top = dst.top - src.top * sy
            return RectF(left, top, left + b.width * sx, top + b.height * sy)
        }
    }

    /** Where an app's icon comes from: its Monet icon (else its colour icon), its colour icon, the icon pack or the theme that was there. */
    internal enum class From { MONET, COLOR, PACK, THEME }

    /**
     * Where an app's icon comes from with an icon pack chosen, as on launchers the module draws packs on: a Monet icon
     * set by hand ([rule]) first, then a colour icon ([color]; "-" is the system's own icon), then the pack's.
     */
    internal fun from(rule: Rules.Kind?, color: String?): From = when {
        rule != null && rule != Rules.Kind.AUTO && rule != Rules.Kind.NONE -> From.MONET
        color == "-" -> From.THEME
        color != null -> From.COLOR
        else -> From.PACK
    }

    /** Whether [e] has a colour icon of its own in [colors] that can be read (else the theme's icon stays). */
    internal fun hasColor(colors: Map<String, String>, e: AppEntry): Boolean {
        val spec = (colors[e.activityTarget] ?: colors[e.pkg])?.takeIf { it != "-" } ?: return false
        return Store.color(spec.substringBefore(':')) != null
    }

    /**
     * File names for [pictures] ((package, class) → PNG): an app's main entry ([main]'s class, else its first) under
     * "<package>", its other entries with a picture of their own under their class name ("<package>#<class>" when the
     * class isn't in the package). An entry with an icon of its own ([own]: declared for it, not its app's) has its
     * picture under its class name in any case: Xiaomi's framework looks an entry's icon up as its app's only where
     * they are the same one (IconCustomizer.getMiuiCustomizedIcon), else draws the entry's own. An entry that is to have the theme's icon ([kept]) keeps its names there; where that is the
     * main one, the others are named by class alone. The second set: every other name of those apps' entries ([all]), to
     * take out of the theme; the third, the entry each file name's picture is.
     */
    internal fun names(
        pictures: Map<Pair<String, String>, ByteArray>,
        all: List<Pair<String, String>>,
        own: Set<Pair<String, String>> = emptySet(),
        kept: Set<Pair<String, String>> = emptySet(),
        main: (String) -> String?,
    ): Triple<Map<String, ByteArray>, Set<String>, Map<String, Pair<String, String>>> {
        val files = LinkedHashMap<String, ByteArray>()
        val replaced = LinkedHashSet<String>()
        val from = LinkedHashMap<String, Pair<String, String>>()
        for ((pkg, list) in pictures.entries.groupBy { it.key.first }) {
            val mainClass = main(pkg)
            val first = if (mainClass != null && (pkg to mainClass) in kept) null else list.firstOrNull { it.key.second == mainClass } ?: list.first()
            if (first != null) {
                files[pkg] = first.value
                from[pkg] = first.key
                replaced += pkg
            }
            for (e in list) {
                if (first != null && e.key !in own && (e === first || e.value.contentEquals(first.value))) continue
                files[classFile(pkg, e.key.second)] = e.value
                from[classFile(pkg, e.key.second)] = e.key
            }
            // (A class outside the package is looked up by its name alone as well.)
            for ((p, cls) in all) if (p == pkg && (p to cls) !in kept) {
                replaced += classFile(pkg, cls)
                replaced += cls
            }
        }
        return Triple(files, replaced, from)
    }

    /** An entry's file name, as IconCustomizer.getFileName makes it. */
    internal fun classFile(pkg: String, cls: String) = if (cls.startsWith(pkg)) cls else "$pkg#$cls"

    /**
     * Alias names of [names] that no app [listed] in the launcher has for its own package: those the theme's own pictures
     * are taken out of too. (An app of that name can be installed and not listed: Security and Theme Store each have a
     * second app whose entry Chinese builds turn off, and the launcher would take the theme's picture for it.)
     */
    internal fun aliasesReplaced(names: Set<String>, listed: Set<String>): Set<String> =
        names.mapNotNullTo(LinkedHashSet()) { n -> ALIASES[n]?.takeIf { it !in listed } }

    /** The same icons under those names as well. */
    internal fun Icons.withAliases(listed: Set<String>): Icons {
        val more = LinkedHashMap(files)
        val moreDarks = LinkedHashMap(darks)
        val moreLives = LinkedHashMap(lives)
        val moreDarkLives = LinkedHashMap(darkLives)
        for ((n, b) in files) ALIASES[n]?.takeIf { it !in files && it !in listed }?.let { a ->
            more[a] = b
            darks[n]?.let { moreDarks[a] = it }
            lives[n]?.let { moreLives[a] = it }
            darkLives[n]?.let { moreDarkLives[a] = it }
        }
        return Icons(more, replaced, packages, moreDarks, moreLives, moreDarkLives)
    }

    // ---- the theme file ---------------------------------------------------------------------------------------------

    /**
     * [base]'s entries (the icons that were applied, or none) but those [icons] replaces, then [icons]' pictures (those
     * for dark mode under "nightmode/"), live icons and HomeTint's mark, written to [out]. Entries with a path that leaves
     * the zip, and HomeTint's former mark, are dropped.
     *
     * Live icons: HomeTint's own clocks and calendars, as one MAML icon each ("fancy_icons"). What becomes of the theme's
     * own ([dynamic]: its dynamicicons, then the built-in theme's, which the system takes what the first lacks from) is up
     * to the launcher:
     *
     * - [older] (HyperOS 1 to 3, a launcher with Java code): with the theme's setting for live icons on, the system adds
     *   dynamicicons to the theme's icons file by file (ThemeResourcesSystem.getIconStream), and the launcher asks for
     *   the layered form first. So HomeTint's picture as the back layer got the built-in icon's other layers over it, and
     *   black corners (the layers are an adaptive icon's, drawn on black, and a theme without ConfigIconMask has a square
     *   for its shape). The setting is therefore off, no app HomeTint draws has a live icon but HomeTint's own, and the
     *   launcher takes its flat picture; the other apps' live icons are copied here ([others]), where they were on.
     *   (Nor are HomeTint's own in the form "animating_icons": asked for before "fancy_icons", it shows as a still.)
     * - HyperOS 4: every app HomeTint draws that has a live icon in the theme gets its picture as one
     *   (HyperOsLive.Live.Still): the launcher takes the theme's icons before its dynamicicons, whatever the form. All
     *   are in "animating_icons" too, where the theme has that form.
     *
     * The theme's icon settings are written with layered icons off, and live ones as said ([settings]); its other
     * settings stay. The theme's own layered icons then go in as flat pictures too ([flattened]).
     *
     * The same icons give the same file, byte for byte, whenever and wherever it is made ([INSTALL] tells by it that
     * nothing changed): HomeTint's entries by name, and one time for all.
     */
    internal fun merge(
        base: File?, icons: Icons, out: File, dynamic: List<File> = emptyList(), older: Boolean = false,
        fit: (ByteArray) -> ByteArray = ::fitted, flatten: (List<ByteArray>) -> ByteArray? = ::flat,
    ) {
        val forms = HashMap<String, MutableSet<HyperOsLive.Form>>()
        if (!older) for (d in dynamic) for ((n, f) in dynamicNames(d)) forms.getOrPut(n) { LinkedHashSet() } += f
        var flats = emptyMap<String, Flat>()
        if (base != null) ZipFile(base).use { zip ->
            flats = flattened(zip, icons.replaced, flatten)
            for ((n, f) in HyperOsLive.named(zip.entries().asSequence().take(LibraryZip.MAX_ENTRIES).map { it.name })) {
                forms.getOrPut(n) { LinkedHashSet() } += f
            }
        }
        val live = if (older) false else true.takeIf { icons.lives.isNotEmpty() || icons.darkLives.isNotEmpty() }
        // (In the phone's time zone, as a zip keeps the hour shown there.)
        val made = GregorianCalendar(2026, Calendar.JANUARY, 1, 12, 0).timeInMillis
        fun entry(name: String) = ZipEntry(name).apply { time = made }
        ZipOutputStream(out.outputStream().buffered()).use { z ->
            val written = HashSet<String>()
            fun put(name: String, bytes: ByteArray) {
                if (!written.add(name)) return
                z.putNextEntry(entry(name))
                z.write(bytes)
                z.closeEntry()
            }
            if (base != null) ZipFile(base).use { zip ->
                var count = 0
                var total = 0L
                for (e in zip.entries()) {
                    if (++count > LibraryZip.MAX_ENTRIES) break
                    val name = e.name
                    if (name.startsWith("/") || name.contains('\\') || name.split('/').any { it == ".." } || name in written) continue
                    if (name == MARK || replaces(name, icons.replaced)) continue
                    // (An icon's layers come before a flat picture of it, IconCustomizer.getMiuiCustomizedIcon.)
                    if (pictureName(name)?.let { it in flats } == true) continue
                    if (e.isDirectory) {
                        z.putNextEntry(entry(name))
                        z.closeEntry()
                        written += name
                        continue
                    }
                    total += e.size.coerceAtLeast(0)
                    if (total > MAX_BYTES) throw java.io.IOException("theme too large")
                    z.putNextEntry(entry(name))
                    if (name == CONFIG) {
                        val text = zip.getInputStream(e).use { LibraryZip.readLimited(it, MAX_CONFIG) }
                            ?: throw java.io.IOException("transform_config.xml too large")
                        z.write(settings(String(text, Charsets.UTF_8), live).toByteArray(Charsets.UTF_8))
                    } else {
                        zip.getInputStream(e).use { it.copyTo(z) }
                    }
                    z.closeEntry()
                    written += name
                }
            }
            if (older && base != null && on(DYNAMIC, base)) for (d in dynamic) others(d, icons.replaced, ::put)
            put(CONFIG, settings("<IconTransform>\n</IconTransform>\n", live).toByteArray(Charsets.UTF_8))
            for ((name, flat) in flats) {
                put("$FOLDER$name.png", flat.light)
                flat.dark?.let { put("$NIGHT$FOLDER$name.png", it) }
            }
            for ((name, png) in icons.files.toSortedMap()) put("$FOLDER$name.png", png)
            for ((name, png) in icons.darks.toSortedMap()) put("$NIGHT$FOLDER$name.png", png)
            // Live icons: HomeTint's own, and its pictures in place of the theme's.
            fun lives(prefix: String, own: Map<String, HyperOsLive.Live>, pictures: (String) -> ByteArray?) {
                val all = java.util.TreeMap(own)
                if (!older) for (n in icons.replaced) if (n in forms && n !in all) pictures(n)?.let { all[n] = HyperOsLive.Live.Still(it) }
                for ((n, l) in all) {
                    // (Not as layers: an adaptive icon is made of them, in the system's shape and not the icon's.)
                    val theirs = if (older) emptySet() else forms[n].orEmpty() - HyperOsLive.Form.LAYERED
                    for (form in setOf(HyperOsLive.Form.FANCY) + theirs) {
                        for ((path, bytes) in HyperOsLive.entries(n, l, form, fit)) put(prefix + path, bytes)
                    }
                }
            }
            lives("", icons.lives) { n -> picture(icons.files, n) }
            lives(NIGHT, icons.darkLives) { n -> picture(icons.darks, n) }
            put(MARK, "made-by=HomeTint\nversion=${BuildConfig.VERSION_CODE}\n".toByteArray())
        }
    }

    /** Whether the icons [base] have their setting [name] on. */
    private fun on(name: String, base: File): Boolean = ZipFile(base).use { zip ->
        val config = zip.getEntry(CONFIG)?.let { e -> zip.getInputStream(e).use { LibraryZip.readLimited(it, MAX_CONFIG) } }
        config != null && isOn(name, String(config, Charsets.UTF_8))
    }

    /**
     * The live icons of [dynamic] (a dynamicicons) but [replaced]'s, to [put] in the theme's icons. None when they can't be
     * read: those apps then have their flat icons.
     */
    private fun others(dynamic: File, replaced: Set<String>, put: (String, ByteArray) -> Unit) {
        val found = LinkedHashMap<String, ByteArray>()
        runCatching {
            ZipFile(dynamic).use { zip ->
                var total = 0L
                for (e in zip.entries().asSequence().take(LibraryZip.MAX_ENTRIES)) {
                    if (e.isDirectory || HyperOsLive.named(sequenceOf(e.name)).isEmpty() || replaces(e.name, replaced)) continue
                    if (e.name.contains('\\') || e.name.split('/').any { it == ".." }) continue
                    val bytes = zip.getInputStream(e).use { LibraryZip.readLimited(it, LibraryZip.MAX_ENTRY_BYTES) } ?: throw java.io.IOException("entry too large")
                    total += bytes.size
                    if (total > MAX_BYTES) throw java.io.IOException("dynamicicons too large")
                    found[e.name] = bytes
                }
            }
        }.onFailure {
            Log.w(TAG, "hyperos icons: dynamicicons unreadable", it)
            return
        }
        for ((name, bytes) in found) put(name, bytes)
    }

    /** A layered icon of the theme as one picture, and as one for dark mode where the theme has layers for it. */
    private class Flat(val light: ByteArray, val dark: ByteArray?)

    /**
     * The layered icons of the theme [zip] ("res/drawable-xxhdpi/<name>/0.png" the back, "1.png" to "4.png" over it) by
     * name, but [replaced]'s: as the pictures the system would make of them, which it no longer does with layered icons
     * off ([settings]). None where the theme has them off itself.
     */
    private fun flattened(zip: ZipFile, replaced: Set<String>, flatten: (List<ByteArray>) -> ByteArray?): Map<String, Flat> {
        val config = zip.getEntry(CONFIG)?.let { e -> zip.getInputStream(e).use { LibraryZip.readLimited(it, MAX_CONFIG) } } ?: return emptyMap()
        if (!isOn(LAYERED, String(config, Charsets.UTF_8))) return emptyMap()
        val names = zip.entries().asSequence().take(LibraryZip.MAX_ENTRIES).map { it.name }.toList()
        val nights = layers(names.filter { it.startsWith(NIGHT) }.map { it.removePrefix(NIGHT) })
        fun picture(paths: List<String>): ByteArray? = flatten(
            paths.map { p -> zip.getInputStream(zip.getEntry(p)).use { LibraryZip.readLimited(it, LibraryZip.MAX_ENTRY_BYTES) } ?: return null },
        )
        val out = LinkedHashMap<String, Flat>()
        for ((name, found) in layers(names)) {
            if (name in replaced) continue
            val paths = generateSequence(0) { it + 1 }.map { found[it] }.takeWhile { it != null }.filterNotNull().toList()
            // (One layer alone is no icon: IconCustomizerUtils.transformToAdaptiveIcon.)
            if (paths.size < 2) continue
            val light = picture(paths) ?: continue
            out[name] = Flat(light, nights[name]?.let { n -> picture(paths.mapIndexed { i, p -> n[i]?.let { NIGHT + it } ?: p }) })
        }
        return out
    }

    /** The layers among theme entries [names], by icon and number, each from the best folder that has it: a phone's ("-sw720dp" is a tablet's), then by density. */
    internal fun layers(names: List<String>): Map<String, Map<Int, String>> {
        fun rank(folder: String) = (if ("-sw" in folder) 10 else 0) + (DENSITIES.indexOf(folder.substringAfterLast('-')).takeIf { it >= 0 } ?: DENSITIES.size)
        val out = java.util.TreeMap<String, HashMap<Int, Pair<Int, String>>>()
        for (path in names) {
            val (folder, name, n) = LAYER_PATH.matchEntire(path)?.destructured ?: continue
            val of = out.getOrPut(name) { HashMap() }
            val before = of[n.toInt()]
            if (before == null || rank(folder) < before.first) of[n.toInt()] = rank(folder) to path
        }
        return out.mapValues { (_, of) -> of.mapValues { it.value.second } }
    }

    /** The icon theme entry [name] is the flat picture of, in either mode; null for any other entry. */
    private fun pictureName(name: String): String? {
        val parts = name.removePrefix(NIGHT).split('/')
        return parts.takeIf { it.size == 3 && it[0] == "res" && it[1].startsWith("drawable") && it[2].endsWith(".png") }?.let { it[2].removeSuffix(".png") }
    }

    /** An icon of [layers] (the back first) as the system draws it, an adaptive icon in its icon shape; null when one can't be read. */
    private fun flat(layers: List<ByteArray>): ByteArray? {
        val pictures = layers.map { png ->
            val (w, h) = ImageHeader.size(png)?.takeIf { maxOf(it.first, it.second) <= LibraryZip.MAX_IMAGE_SIDE } ?: return null
            // (The middle two thirds show, [SIZE] a side: larger ones are read at a half or less.)
            val options = BitmapFactory.Options().apply { inSampleSize = (minOf(w, h) / (SIZE * 3 / 2)).coerceAtLeast(1) }
            (BitmapFactory.decodeByteArray(png, 0, png.size, options) ?: return null).toDrawable(Resources.getSystem())
        }
        val out = createBitmap(SIZE, SIZE)
        AdaptiveIconDrawable(pictures.first(), LayerDrawable(pictures.drop(1).toTypedArray())).apply { setBounds(0, 0, SIZE, SIZE) }.draw(Canvas(out))
        return Store.png(out)
    }

    /**
     * Whether Xiaomi's launcher is one before HyperOS 4's (which has no Java code), see [merge]: it, and not the home app
     * in use, which may be another maker's today and Xiaomi's tomorrow.
     */
    private fun older(ctx: Context): Boolean {
        val home = homeApp(ctx)
        val xiaomi = home?.takeIf { it.packageName in LAUNCHERS }
            ?: LAUNCHERS.firstNotNullOfOrNull { runCatching { ctx.packageManager.getApplicationInfo(it, 0) }.getOrNull() }
        return (xiaomi ?: home)?.let { it.flags and ApplicationInfo.FLAG_HAS_CODE != 0 } ?: true
    }

    private fun homeApp(ctx: Context): ApplicationInfo? = runCatching {
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        ctx.packageManager.resolveActivity(home, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.applicationInfo
    }.getOrNull()

    /** Picture [png] of a whole icon on a live icon's canvas. */
    private fun fitted(png: ByteArray): ByteArray {
        val side = HyperOsLive.SIZE
        if (ImageHeader.size(png) == side to side) return png
        val b = BitmapFactory.decodeByteArray(png, 0, png.size) ?: return png
        val out = createBitmap(side, side)
        Canvas(out).drawBitmap(b, null, RectF(0f, 0f, side.toFloat(), side.toFloat()), Paint(Paint.FILTER_BITMAP_FLAG))
        return Store.png(out)
    }

    /** The picture [files] has for name [n]: its own, else that of the app it is an entry of ("<package>#<class>", "<package>.<class>"). */
    private fun picture(files: Map<String, ByteArray>, n: String): ByteArray? =
        files[n] ?: files.keys.filter { n.startsWith("$it#") || n.startsWith("$it.") }.maxByOrNull { it.length }?.let { files[it] }

    /**
     * [config] (the theme's transform_config.xml) with layered icons off, and live ones on or off as [live] says (null: as
     * they are). Its other settings stay. HomeTint's pictures are flat, and with layered icons on (the built-in theme has them on)
     * IconCustomizer.getMiuiCustomizedIcon asks getAdaptiveIcon first: an app's own adaptive icon, or Xiaomi's for it
     * (miui_mod_icons), and only for an app with neither the theme's picture. So Settings, the share sheet and every
     * other screen but the launcher kept the apps' own icons. (A theme's own layered icons: [flattened].)
     */
    internal fun settings(config: String, live: Boolean?): String {
        // (An empty root written as one tag: opened, so settings can go in.)
        var out = config.replace(Regex("<IconTransform(\\s[^>]*)?/>")) { "<IconTransform${it.groupValues[1]}>\n</IconTransform>" }
        for ((name, on) in listOfNotNull(LAYERED to false, live?.let { DYNAMIC to it })) {
            val tag = tag(name)
            val line = "<Config name=\"$name\" value=\"$on\" />"
            out = if (tag.containsMatchIn(out)) tag.replace(out, Regex.escapeReplacement(line))
            else out.replaceFirst("</IconTransform>", "    $line\n</IconTransform>")
        }
        return out
    }

    /**
     * The theme's setting [name] as IconCustomizer.loadIconConfig reads it: any case, in either quotes, written as one tag
     * or as a pair. (A later one of the same name wins, so one added at the end does too.)
     */
    private fun tag(name: String) = Regex("<Config\\s+name\\s*=\\s*([\"'])$name\\1[^>]*?(/>|>\\s*</Config\\s*>)", RegexOption.IGNORE_CASE)

    /** Whether [config] has its setting [name] on (off without a word of it). */
    internal fun isOn(name: String, config: String): Boolean =
        tag(name).findAll(config).lastOrNull()?.value?.contains(Regex("\\bvalue\\s*=\\s*[\"']true[\"']", RegexOption.IGNORE_CASE)) == true

    /**
     * Whether theme entry [name] is one of [replaced]'s: its picture in any density or screen-width folder, a layer of
     * it there ("<name>/0.png"), or its live icon in any form, in either mode ("nightmode/" too).
     */
    internal fun replaces(name: String, replaced: Set<String>): Boolean {
        val path = name.removePrefix(NIGHT)
        HyperOsLive.Form.entries.firstOrNull { path.startsWith(it.folder) }?.let { form ->
            return path.substring(form.folder.length).substringBefore('/') in replaced
        }
        if (!path.startsWith("res/drawable") || !path.endsWith(".png")) return false
        val parts = path.split('/')
        return when (parts.size) {
            3 -> parts[2].removeSuffix(".png") in replaced
            4 -> LAYER.matches(parts[3]) && parts[2] in replaced
            else -> false
        }
    }

    // ---- root scripts -----------------------------------------------------------------------------------------------

    /**
     * [body] after the shared part: paths and the refresh, where @APK@ is this app's code (for app_process, checked to
     * be an installed app's base.apk) and @HOME@ the home app. Only fixed text and checked paths and names go in.
     */
    private fun script(body: String, ctx: Context): String {
        val apk = ctx.applicationInfo.sourceDir.takeIf { PATH.matches(it) && it.startsWith("/data/app/") && it.endsWith("/base.apk") } ?: ""
        return script(body, apk, homeApp(ctx)?.packageName?.takeIf(PKG::matches) ?: "")
    }

    internal fun script(body: String, apk: String, home: String) = (PRELUDE + body).replace("@APK@", apk).replace("@HOME@", home)

    /**
     * The checksums of the icons in place and of HomeTint's record, $cur and $mine ("-": none). An install stopped between
     * putting the icons in place and recording them has its record finished. Icons that carry HomeTint's mark ([merge]
     * writes it last, so its name stands at the end of the file) are HomeTint's whatever the record says, $found=1: up to
     * 1.1.0-beta.4 a power cut in the first half minute after a write left the record empty, or the icons damaged.
     */
    private val FIND = $$"""
        T=$$THEME
        I=$$ICONS
        S=$$STATE
        marked() { tail -c 512 "$1" 2>/dev/null | tr -d '\000' | grep -qF '$$MARK'; }
        cur=-
        if [ -s "$I" ]; then cur=$(sha256sum "$I" | cut -d' ' -f1); fi
        p="$S/icons.sha256.new"
        if [ -s "$p" ] && [ "$cur" = "$(cat "$p")" ]; then mv -f "$p" "$S/icons.sha256" || true; fi
        mine=-
        if [ -s "$S/icons.sha256" ]; then mine=$(cat "$S/icons.sha256"); fi
        found=0
        if [ "$cur" != - ] && [ "$cur" != "$mine" ] && marked "$I"; then mine=$cur; found=1; fi
    """.trimIndent() + "\n"

    /** What is there, for [state]: "name=value" lines. */
    internal val READ_STATE = "[ -d $THEME ] || { echo dir=0; exit 0; }\n" + FIND + $$"""
        echo "dir=1"
        [ "$cur" = - ] || echo "cur=$cur"
        [ "$mine" = - ] || echo "mine=$mine"
        echo "found=$found"
        [ -f "$S/refresh" ] && echo "due=1"
        echo "drawn=$(settings get global is_default_icon 2>/dev/null)"
    """.trimIndent() + "\n"

    /**
     * Lets HomeTint start by itself on Chinese builds, where the Autostart permission is off for apps the user installs.
     * Without it the system drops a closed app's jobs for good when their time comes (JobServiceContextImpl.checkIfCancelJob)
     * and tells it of no restart, so dark mode, new colours and new apps would wait until HomeTint is opened. (Other
     * builds ask for it in neither case.) Prints what it was, which [autostartBack] puts back with the switch off.
     */
    internal val ALLOW_AUTOSTART = $$"""
        m=allow
        case "$(getprop ro.product.mod_device)" in *_global*) ;; *)
          case "$(cmd appops get $${BuildConfig.APPLICATION_ID} $$AUTO_START 2>/dev/null)" in *": ignore"*) m=ignore;; *": deny"*) m=deny;; esac;;
        esac
        [ $m = allow ] || cmd appops set $${BuildConfig.APPLICATION_ID} $$AUTO_START allow >/dev/null 2>&1 || m=allow
        echo "autostart=$m"
    """.trimIndent() + "\n"

    /** The line that turns Autostart off again where it [was] ([ALLOW_AUTOSTART]); none where HomeTint changed nothing. */
    internal fun autostartBack(was: String?): String =
        if (was == "ignore" || was == "deny") "cmd appops set ${BuildConfig.APPLICATION_ID} $AUTO_START $was >/dev/null 2>&1 || true\n" else ""

    private val PRELUDE = "set -e\numask 022\n[ -d $THEME ]\n" + FIND + $$"""
        flush() { # files and folders to the disk: after a power cut what was only written is empty (all there is, where there is no fsync)
          fsync "$@" 2>/dev/null || sync || true
        }
        label() { stat -c %C "$1" 2>/dev/null || ls -Zd "$1" | cut -d' ' -f1; }
        attrs() { # like the theme folder's own files
          chown "$(stat -c %u:%g "$T")" "$1"
          chmod "$2" "$1"
          chcon "$(label "$T")" "$1" 2>/dev/null || true
        }
        folders() { # the one HomeTint keeps its record in
          # (.runtime is the theme app's own folder, made for its owner alone: that stays. The system's check runs as
          # another user, one of the folder's group, and reads the record there, see ThemeGuard: both folders let the group
          # and the others through. With o+x alone the group stays out, and the system takes the icons away.)
          R="$T/.runtime"
          if [ ! -d "$R" ]; then mkdir "$R"; attrs "$R" 755; fi
          chmod go+x "$R"
          [ -d "$S" ] || mkdir "$S"
          attrs "$S" 755
        }
        pending() { # the checksum of the icons to be put in place, their record once they are (FIND)
          echo "$1" > "$S/icons.sha256.new"
          chmod 644 "$S/icons.sha256.new"
          flush "$S/icons.sha256.new" "$S"
        }
        record() {
          mv -f "$S/icons.sha256.new" "$S/icons.sha256"
          flush "$S"
        }
        if [ $found = 1 ]; then folders; pending "$cur"; record; fi
        # The icons that were there before HomeTint's: none where their copy is empty (a power cut) or of HomeTint's own.
        kept() { [ -s "$S/icons.orig" ] && ! marked "$S/icons.orig"; }
        default_icon() { # the launcher's setting as it was before HomeTint's icons
          v=$(cat "$S/default_icon" 2>/dev/null || echo null)
          if [ "$v" = null ] || [ -z "$v" ]; then
            settings delete global is_default_icon >/dev/null 2>&1 || true
          else
            settings put global is_default_icon "$v" >/dev/null 2>&1 || true
          fi
        }
        # What was there before HomeTint's icons, where they are in place still, or were only taken away (back=1 then). The
        # system's check for rights takes the file alone; the theme app, which applied another theme without icons (or
        # reset it), writes the launcher's setting as well, 0 for a theme without them. That theme stays as it is.
        back=0
        put_back() {
          if [ "$cur" = - ]; then
            if [ "$mine" = - ] && ! kept; then return 0; fi
            [ "$(settings get global is_default_icon 2>/dev/null)" = 1 ] || return 0
          elif [ "$cur" != "$mine" ]; then
            return 0
          fi
          if kept; then
            [ -s "$S/default_icon" ] || echo 1 > "$S/default_icon" # (lost the same way: a theme with icons sets it to 1)
            attrs "$S/icons.orig" 644
            flush "$S/icons.orig"
            mv -f "$S/icons.orig" "$I" || exit 1
            flush "$T"
          elif [ "$cur" != - ]; then
            rm -f "$I"
          fi
          default_icon
          back=1
        }
        refresh() {
          rm -f "$S/refresh"
          apk='@APK@'
          if [ -n "$apk" ] && [ -f "$apk" ]; then
            CLASSPATH="$apk" app_process /system/bin moe.shiomi.hometint.app.ThemeRefresh 2>&1 | tail -n 3 || true
          fi
          am broadcast --user 0 -a miui.intent.action.ACTION_THEME_CHANGED >/dev/null 2>&1 || true
        }
        quiet() { # no app in front that would be built anew: the screen off, the home screen or HomeTint there
          if [ "$(dumpsys deviceidle get screen 2>/dev/null)" = false ]; then return 0; fi
          front=$(dumpsys activity top-resumed 2>/dev/null | sed -n 's/^packageName=\([^ ]*\).*/\1/p' | head -n 1)
          case "$front" in ''|'@HOME@'|'$${BuildConfig.APPLICATION_ID}') return 0;; esac
          return 1
        }
        # With an app in front the apps are told once it no longer is, by a process of its own: HomeTint's may end any time,
        # and a job may only run for some minutes a day. "$S/refresh" says that they are still to be told, for the next
        # run where that process ended too (a restart), the rounds waited and who waits: a later run takes over.
        refresh_soon() {
          if quiet; then refresh; return 0; fi
          me=$$
          n=0
          read -r n who < "$S/refresh" || n=0
          echo "$n $me" > "$S/refresh"
          (
            while [ "$n" -lt $$ROUNDS ]; do
              sleep 15
              read -r n who < "$S/refresh" || exit 0
              [ "$who" = "$me" ] || exit 0
              n=$((n + 1))
              echo "$n $me" > "$S/refresh"
              if quiet; then break; fi
            done
            # (HomeTint updated or removed meanwhile: its next run tells them.)
            [ -f '@APK@' ] || exit 0
            refresh
          ) </dev/null >/dev/null 2>&1 &
          echo later
        }

    """.trimIndent() + "\n"

    /** The theme to put HomeTint's pictures into: the one before HomeTint's, the applied one, or the built-in one. */
    private val COPY_BASE = $$"""
        src=""
        if [ "$mine" != - ] && [ "$cur" = "$mine" ]; then
          if kept; then src="$S/icons.orig"; fi
        elif [ "$cur" != - ]; then
          src="$I"
        fi
        if [ -z "$src" ]; then
          for d in $${DEFAULTS.joinToString(" ")}; do [ -f "$d" ] && { src="$d"; break; }; done
        fi
        [ -n "$src" ] && cat "$src" > '@BASE@'
        echo "base=${src:--}"
        # The theme's live icons, and the built-in theme's (the system takes what the first lacks from those).
        dyn=""
        [ -f "$T/dynamicicons" ] && { dyn="$T/dynamicicons"; cat "$dyn" > '@DYN@'; }
        for d in $${DEFAULT_LIVE.joinToString(" ")}; do [ -f "$d" ] && { dyn="$dyn $d"; cat "$d" > '@BUILTIN@'; break; }; done
        echo "dynamic=${dyn:--}"
    """.trimIndent() + "\n"

    /**
     * Puts the made icons in place when the applied ones are still those read before (@EXPECT@), keeping what was
     * there and the launcher's "default icon" setting the first time (the theme manager sets it to 1 for a theme's
     * icons; the launcher then leaves their shape as drawn).
     */
    internal val INSTALL = $$"""
        [ "$cur" = '@EXPECT@' ] || { echo changed; exit 0; }
        folders
        # (The apps looked at for these icons: the module tells of others alone, SystemNewApps.)
        cat '@APPS@' > "$S/apps"
        attrs "$S/apps" 644
        # (HyperOS reads no part of a theme without this folder, ThemeCompatibility: its theme app makes it with the first
        # theme applied, so a phone that never had one has none. It stays after HomeTint, as after a theme.)
        V="$T/compatibility-v12"
        if [ ! -d "$V" ]; then mkdir "$V"; attrs "$V" 755; fi
        # (The very icons that are in place, as after an app's update that left its icon as it was: no app is told.)
        if [ "$mine" != - ] && [ "$cur" = "$mine" ] && [ "$(sha256sum '@NEW@' | cut -d' ' -f1)" = "$mine" ]; then
          settings put global is_default_icon 1 >/dev/null 2>&1 || true
          echo installed
          echo same
          if [ -f "$S/refresh" ]; then refresh_soon; fi
          exit 0
        fi
        if [ "$mine" = - ]; then
          rm -f "$S/icons.orig" "$S/icons.none" "$S/default_icon"
          if [ "$cur" != - ]; then cp -p "$I" "$S/icons.orig"; flush "$S/icons.orig"; else : > "$S/icons.none"; fi
          v=$(settings get global is_default_icon 2>/dev/null || true)
          echo "${v:-null}" > "$S/default_icon"
          flush "$S/default_icon"
        fi
        n="$S/icons.new"
        rm -f "$n"
        cat '@NEW@' > "$n"
        [ -s "$n" ]
        attrs "$n" 644
        flush "$n"
        [ -f "$S/refresh" ] || echo "0 -" > "$S/refresh"
        pending "$(sha256sum "$n" | cut -d' ' -f1)"
        # (The icons first, then their record: a run stopped in between is finished by the next one, which finds the
        # pending record matching the icons in place, see FIND. Each step is on the disk before the next.)
        mv -f "$n" "$I"
        flush "$T" "$R" "$S"
        record
        settings put global is_default_icon 1 >/dev/null 2>&1 || true
        echo installed
        refresh_soon
    """.trimIndent() + "\n"

    /** Tells the apps of the icons in place, where that is still to do. */
    internal val REFRESH = $$"""
        if [ -f "$S/refresh" ]; then refresh_soon; fi
    """.trimIndent() + "\n"

    /** Puts back what was there before HomeTint's icons, unless another theme took their place by now, and leaves nothing of HomeTint's. */
    internal val RESTORE = $$"""
        if [ ! -d "$S" ]; then echo nothing; exit 0; fi
        put_back
        rm -rf "$S"
        echo restored
        if [ $back = 1 ]; then refresh; fi
    """.trimIndent() + "\n"
}

// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import androidx.annotation.WorkerThread
import androidx.core.graphics.createBitmap
import androidx.core.graphics.drawable.toDrawable
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream
import java.util.Locale
import moe.shiomi.hometint.app.data.PackExtras.Companion.turns
import moe.shiomi.hometint.core.IconRender
import moe.shiomi.hometint.format.HwtTheme
import moe.shiomi.hometint.format.LibraryZip
import moe.shiomi.hometint.format.Safe
import moe.shiomi.hometint.format.SystemApps

/**
 * A library written as a Huawei / Honor theme ([HwtTheme]): one icon for each app it has an icon for, the colour icon
 * where there is one (at its own size, a smaller one made [HwtTheme.ICON_SIDE] a side; an adaptive one's layers beside
 * it, EMUI 11's "<name>/foreground.png"), else the Monet icon drawn in the wallpaper's colours as HomeTint shows it now.
 * What HomeTint draws on the phone's icon shape (Monet icons, the colour icons of a library cut to it) has the room around
 * it the makers' own icons have (HwtTheme.plateSide): launchers add none, nor a shape.
 * A theme of its own also gets what the library keeps of an icon pack that a theme can say (PackExtras): the look for
 * apps without an icon (icon_background_NN, icon_mask, icon_border; the phone's icon shape as the mask when the library
 * has none), clocks, calendars' backgrounds and a calendar's days
 * ("dynamic_icons/<package>/…") and icons for launchers' keywords (":CAMERA.png"). A library imported from a theme is
 * written over that theme: its icons change, everything else in it stays. Otherwise the wallpapers and previews a
 * theme needs are made of the same colours and the first icons; the description takes the library's name (its Chinese
 * name as the Chinese title), author, designer, version and description.
 */
object HwtExport {
    /** Icons shown on the previews, at most. */
    private const val PREVIEW_ICONS = 24

    /** Most bytes read from a theme written over ([HwtTheme.rewrite]): its wallpapers, fonts, videos. */
    private const val REWRITE_BUDGET = 512L shl 20

    /** Largest side of the look for apps without an icon written here. */
    private const val MAX_FALLBACK_SIDE = 512

    private const val DYNAMIC = "dynamic_icons"

    /** The one package Huawei's and Honor's launchers take a calendar's picture for each day from. */
    private const val CALENDAR = "com.android.calendar"

    /** A clock's hands as Huawei's clock names them. */
    private val HANDS = linkedMapOf(
        LibraryZip.ClockRole.HOUR to "ic_deskclock_hour", LibraryZip.ClockRole.MINUTE to "ic_deskclock_minute",
        LibraryZip.ClockRole.SECOND to "ic_deskclock_second",
    )

    /**
     * How a library's pictures are drawn into a theme, as HomeTint shows them: [shaped], its colour icons cut to the
     * phone's icon shape (LibraryRef.shape); [sizes], its Monet icons at the sizes set in this configuration
     * (Previews.glyphScale), null for icons as they are (a pack's, which has them at its sizes already).
     */
    private class Style(val shaped: Boolean, private val sizes: Config?) {
        constructor(lib: LibraryRef?, sizes: Config?) : this(lib?.shape == ColorShape.SYSTEM, sizes)

        /** The size of the Monet glyph for app [target] (null: for none). */
        fun scale(target: String?): Float = sizes?.let { Previews.glyphScale(it, target) } ?: 1f
    }

    /**
     * Writes library [lib] to [out] as a theme: over the theme it was imported from when it was (only the icons and
     * its title change), else a theme of its own. Its title is none of [taken] (titles in lower case: the themes the
     * theme app lists already, which passes over another theme of the same title). Returns the icons written;
     * [Libraries.NoIconsException] when none is for an app. [progress]: how far it is, 0 to 1 (the library the theme
     * holds takes about half of it).
     */
    @WorkerThread
    fun write(ctx: Context, lib: LibraryRef, out: OutputStream, taken: Set<String> = emptySet(), progress: (Float) -> Unit = {}, leftOut: (Int) -> Unit = {}): Int {
        val chosen = chosen(Store.libraryIcons(lib.id))
        // (Only icons for an app can be named in a theme.)
        if (chosen.keys.none { HwtTheme.iconName(it) != null }) throw Libraries.NoIconsException()
        val extras = Store.packExtras(lib.id)
        val style = Style(lib, Store.config)
        val name = lib.name to lib.title(Locale.SIMPLIFIED_CHINESE)
        Store.themeOriginal(lib.id)?.let { base ->
            // (Not the title of the theme it came from, which may be listed too.)
            val own = runCatching { LibraryZip.open(base).use { z -> z.getEntry(HwtTheme.DESCRIPTION)?.let { e ->
                LibraryZip.readLimited(z.getInputStream(e), 64 shl 10)?.let(HwtTheme::description) } } }.getOrNull()
            val from = setOfNotNull(own?.title, own?.titleCn).map { it.lowercase() }.filter { it.isNotEmpty() }
            val titles = if (name.first.lowercase() in from || name.second.lowercase() in from) "${name.first} (HomeTint)" to "${name.second} (HomeTint)" else name
            return withLibrary(ctx, lib, Store.libraryIcons(lib.id), extras, { progress(it / 2) }) { f -> rewrite(ctx, base, chosen, extras, style, out, unique(titles, taken + from), leftOut, f) }
        }
        val author = lib.author.ifEmpty { HwtTheme.WRITER }
        val (title, titleCn) = unique(name, taken)
        val description = HwtTheme.Description(
            title = title,
            titleCn = titleCn,
            author = author,
            designer = lib.designer.ifEmpty { author },
            brief = lib.description,
        )
        return withLibrary(ctx, lib, Store.libraryIcons(lib.id), extras, { progress(it / 2) }) { f ->
            writeTheme(ctx, description, chosen, extras, style, out, { n, all -> progress(0.5f + 0.5f * n / all) }, leftOut, f)
        }
    }

    /**
     * [write] given library [lib] ([icons], [extras]) as a library zip in a temporary file, for the theme to hold as it
     * is (HwtTheme.LIBRARY: a library made of the theme is the same library again); null when it can't be written.
     */
    private fun <T> withLibrary(ctx: Context, lib: LibraryRef?, icons: List<LibIcon>, extras: PackExtras?, progress: (Float) -> Unit = {}, write: (File?) -> T): T {
        // (Not when only what the system uses is wanted: UiPrefs.fullConversion.)
        val f = lib?.takeIf { moe.shiomi.hometint.app.UiPrefs.fullConversion && Exports.size(it) < HwtTheme.MODULE_BYTES * STORED_TO_ZIP }?.let {
            val f = File.createTempFile("library", ".zip", ctx.cacheDir)
            try {
                // (No further than a theme has room for: a larger library goes as its icons alone.)
                Capped(f.outputStream(), HwtTheme.MODULE_BYTES).use { o -> Libraries.writeZip(lib, icons, extras, o) { n, all -> progress(n.toFloat() / all) } }
                f
            } catch (_: java.io.IOException) {
                f.delete()
                null
            }
        }
        try {
            return write(f)
        } finally {
            f?.delete()
        }
    }

    /** A library's pictures on the phone take at most this many times what they take in a zip: past it, it isn't tried. */
    private const val STORED_TO_ZIP = 3

    /** [out] up to [max] bytes; past that it fails. */
    internal class Capped(out: OutputStream, private var max: Long) : java.io.FilterOutputStream(out) {
        private fun take(n: Int) {
            max -= n
            if (max < 0) throw java.io.IOException("too large")
        }

        override fun write(b: Int) {
            take(1)
            out.write(b)
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            take(len)
            out.write(b, off, len)
        }
    }

    /** [titles] (title, Chinese title), or both with " 2", " 3"… after them when either is one of [taken] (lower case). */
    fun unique(titles: Pair<String, String>, taken: Set<String>): Pair<String, String> {
        fun free(t: Pair<String, String>) = t.first.lowercase() !in taken && t.second.lowercase() !in taken
        if (free(titles)) return titles
        return (2..999).asSequence().map { "${titles.first} $it" to "${titles.second} $it" }.firstOrNull(::free) ?: titles
    }

    /**
     * A theme of its own written to [out]: [description], [icons] (a library's, not in the list: Convert) and what of
     * [extras] a theme can say; its wallpapers and previews made of the wallpaper's colours and the first icons.
     * Returns the icons written; [Libraries.NoIconsException] when none is for an app.
     */
    @WorkerThread
    internal fun writeTheme(ctx: Context, description: HwtTheme.Description, icons: List<LibIcon>, extras: PackExtras?, out: OutputStream,
                            leftOut: (Int) -> Unit = {}, lib: LibraryRef? = null): Int =
        withLibrary(ctx, lib, icons, extras) { f -> writeTheme(ctx, description, chosen(icons), extras, Style(lib, sizes = null), out, leftOut = leftOut, library = f) }

    private fun writeTheme(ctx: Context, description: HwtTheme.Description, chosen: Map<String, List<LibIcon>>, extras: PackExtras?, style: Style,
                           out: OutputStream, progress: (Int, Int) -> Unit = { _, _ -> }, leftOut: (Int) -> Unit = {}, library: File? = null): Int {
        val (from, to) = Previews.gradient(ctx)
        // Few icons held at a time (a library may have thousands); the first ones kept for the previews.
        val shown = ArrayList<Bitmap>()
        var written = 0
        var left = 0
        val named = names(ctx, chosen)
        // (A package's layers only when each of its entry points here has layers of its own: see packagesOfEntryPoints.)
        val entryPackages = packagesOfEntryPoints(chosen)
        fun layered(n: Named) = n.icons.firstOrNull()?.let { it.color && extras?.layers?.containsKey(it.file) == true } == true
        val flatPackages = named.filter { (name, n) -> name in entryPackages && !layered(n) }.mapTo(HashSet()) { entryPackages.getValue(it.key) }
        HwtTheme.write(out, description, { put ->
            // The look for other apps, clocks, calendars and other dynamic pictures first: icons past what a theme holds
            // are left out, not these.
            var layers = false
            if (chosen.keys.any { HwtTheme.iconName(it) != null }) {
                layers = putLook(ctx, extras?.fallback, put)
                extras?.let { putExtras(ctx, it, style, named[CALENDAR]?.icons?.firstOrNull(), put) }
            }
            var done = 0
            val all = named.size
            // (Drawn on every core, written in turn: drawing is what takes long.)
            InOrder.run(named.entries.asSequence(), work = { (_, n) -> n.icons.firstNotNullOfOrNull { i -> picture(ctx, i, style)?.let { i to it } } }) { (name, named), made ->
                if (done++ % 10 == 0) progress(done, all)
                val (icon, png) = made ?: return@run
                // (Names are each other's only once: one not put did not fit, HwtTheme.MODULE_ENTRIES and MODULE_BYTES.)
                if (!put("$name.png", png)) {
                    if (named.app) left++
                    return@run
                }
                // (Its layers only where the look for other apps, which launchers put them through too, leaves them as they
                // are: the picture is drawn as it is.)
                if (layers && icon.color && name !in flatPackages) putLayers(extras, icon.file, name, put)
                // (An entry point's icon under its package's name too: the same app.)
                if (!named.app) return@run
                written++
                if (shown.size < PREVIEW_ICONS) Libraries.decodeSampled(png, HwtTheme.ICON_SIDE)?.let { shown += it }
            }
        }, extras?.calendarText, library) { path ->
            val (w, h) = HwtTheme.PICTURES.getValue(path)
            jpeg(picture(w, h, from, to, if (path in WITH_ICONS) shown else emptyList()))
        }
        if (written == 0) throw Libraries.NoIconsException()
        if (left > 0) leftOut(left)
        return written
    }

    /**
     * The package of each entry point [chosen] names, by the name its icon goes under in a theme (its class name).
     * Huawei's and Honor's launchers look an entry point up as "<class>/" (layers), then "<package>/", then "<class>.png",
     * then "<package>.png" (HwResourcesImpl.getThemeIcon, HarmonyOS 4.2 and MagicOS alike): a package's layers stand in
     * front of an entry point's picture alone.
     */
    private fun packagesOfEntryPoints(chosen: Map<String, List<LibIcon>>): Map<String, String> = chosen.keys.mapNotNull { target ->
        val t = Safe.target(target)?.takeIf { '/' in it } ?: return@mapNotNull null
        (HwtTheme.iconName(t)?.removeSuffix(".png") ?: return@mapNotNull null) to t.substringBefore('/')
    }.toMap()

    /** Icons [icons] under a name in a theme; [app]: for an app or entry point of its own (else its package's name). */
    private class Named(val icons: List<LibIcon>, val app: Boolean)

    /**
     * The names [chosen]'s icons go under in a theme (without ".png"). Huawei's and Honor's launchers look an icon up
     * as "<activity class>.png" only when the launcher activity has an icon of its own, else as "<package>.png" (EMUI
     * 11's HwThemeManagerImpl and HwResourcesImpl, as Magic Themer read them; MagicOS keeps that): Contacts, which
     * shares its package with Phone and has no icon of its own, is found by its package. So an entry point's icon goes
     * under its class name, and when nothing is for its package alone, also under the package's name: the icon of the
     * first of its entry points without an icon of its own on this phone, else of its first one (not Phone's, which
     * Huawei's and Honor's Contacts package has as an entry point of its own). And a system app's icon goes under the
     * names Huawei's and Honor's themes give that kind of app too (SystemApps), when nothing else is under them.
     */
    private fun names(ctx: Context, chosen: Map<String, List<LibIcon>>): Map<String, Named> {
        val out = LinkedHashMap<String, Named>()
        val entries = LinkedHashMap<String, MutableList<Pair<String, List<LibIcon>>>>()
        for ((target, icons) in chosen) {
            val t = Safe.target(target) ?: continue
            val name = HwtTheme.iconName(t)?.removeSuffix(".png") ?: continue
            if (name !in out) out[name] = Named(icons, app = true)
            val act = t.substringAfter('/', "")
            if (act.isNotEmpty()) entries.getOrPut(t.substringBefore('/')) { ArrayList(2) } += act to icons
        }
        val pm = ctx.packageManager
        for ((pkg, all) in entries) {
            if (pkg in out) continue
            val acts = all.filter { (act, _) -> SystemApps.roleOf("$pkg/$act")?.key != "dialer" || SystemApps.roleOf(pkg)?.key == "dialer" }
            if (acts.isEmpty()) continue
            val plain = acts.firstOrNull { (act, _) ->
                runCatching {
                    pm.getActivityInfo(android.content.ComponentName(pkg, act), android.content.pm.PackageManager.MATCH_DISABLED_COMPONENTS).icon == 0
                }.getOrDefault(false)
            }
            out[pkg] = Named((plain ?: acts.first()).second, app = false)
        }
        // A kind of system app: the library's icon for one under Huawei's and Honor's names for it first, then one for
        // an app on this phone, then any (an app's own before an entry point's).
        val byRole = HashMap<SystemApps.Role, MutableList<Pair<String, List<LibIcon>>>>()
        for ((target, icons) in chosen) {
            val t = Safe.target(target) ?: continue
            SystemApps.roleOf(t)?.let { byRole.getOrPut(it) { ArrayList(2) } += t to icons }
        }
        for (r in SystemApps.ROLES) {
            if (r.theme.all { it in out }) continue
            val icons = byRole[r]?.minByOrNull { (t, _) ->
                val pkg = t.substringBefore('/')
                val rank = if (pkg in r.theme || t.substringAfter('/', "") in r.theme) 0 else if (installed(ctx, pkg)) 2 else 4
                rank + if ('/' in t) 1 else 0
            }?.second ?: continue
            for (n in r.theme) if (n !in out) out[n] = Named(icons, app = false)
        }
        // The names of apps on this phone and of kinds of system app first: a theme has room for only so many icons
        // (HwtTheme.MODULE_ENTRIES, MODULE_BYTES), those past it are left out.
        val here = runCatching {
            pm.queryIntentActivities(android.content.Intent(android.content.Intent.ACTION_MAIN).addCategory(android.content.Intent.CATEGORY_LAUNCHER), 0)
                .mapTo(HashSet()) { it.activityInfo.packageName }
        }.getOrDefault(emptySet())
        val first = chosen.keys.mapNotNullTo(HashSet()) { t ->
            Safe.target(t)?.takeIf { it.substringBefore('/') in here }?.let { HwtTheme.iconName(it)?.removeSuffix(".png") }
        }
        return out.entries.sortedBy { (n, v) -> if (!v.app || n in first) 0 else 1 }.associateTo(LinkedHashMap()) { it.key to it.value }
    }

    private fun installed(ctx: Context, pkg: String): Boolean = runCatching { ctx.packageManager.getPackageInfo(pkg, 0); true }.getOrDefault(false)

    /** The layers of adaptive colour icon [file] (PackExtras.layers) as EMUI 11 has them, beside its icon [stem]. */
    private fun putLayers(extras: PackExtras?, file: String, stem: String, put: HwtTheme.Put) {
        val l = extras?.layers?.get(file) ?: return
        // (Both or neither: a launcher draws an adaptive icon of a foreground with no background on nothing.)
        val foreground = l.foreground?.let(::colorFile) ?: return
        val background = l.background?.let(::colorFile) ?: return
        val _ = put.all(listOf("$stem/foreground.png" to foreground, "$stem/background.png" to background))
    }

    /**
     * What of [x] a theme can say, but its look for apps without an icon ([putLook]): the dynamic icons (clocks,
     * calendars' backgrounds and days, other pictures) only of the apps [open] says (writing over a theme: those whose
     * icons give way to the library's). [calendar]: the icon the theme has under [CALENDAR].
     */
    private fun putExtras(ctx: Context, x: PackExtras, style: Style, calendar: LibIcon?, put: HwtTheme.Put, open: (String) -> Boolean = { true }) {
        val clocks = HashSet<String>()
        for ((target, clock) in x.clocks.entries.sortedBy { SystemApps.roleOfThemeName(it.key.substringBefore('/')) == null }) {
            for (pkg in alsoAs(target)) if (pkg !in clocks && open(pkg) && putClock(ctx, pkg, clock, style, style.scale(target), put)) clocks += pkg
        }
        val calendars = HashSet<String>()
        for ((target, file) in x.dateBackgrounds.entries.sortedBy { SystemApps.roleOfThemeName(it.key.substringBefore('/')) == null }) {
            val png = (if (style.shaped) picture(ctx, file, color = true, target, style) else colorFile(file)) ?: continue
            for (pkg in alsoAs(target)) if (pkg !in calendars && open(pkg) && put("$DYNAMIC/$pkg/calendar_background.png", png)) calendars += pkg
        }
        // (Launchers take a background first, and its day only without one.)
        if (CALENDAR !in calendars && open(CALENDAR)) putDays(ctx, x, style, calendar, put)
        // Other dynamic pictures (a weather icon's), each app's under the names Huawei's and Honor's themes give it too.
        val dynamic = HashSet<String>()
        for ((target, pictures) in x.dynamic.entries.sortedBy { SystemApps.roleOfThemeName(it.key) == null }) {
            for (pkg in alsoAs(target)) {
                if (pkg in dynamic || !open(pkg)) continue
                var any = false
                for ((name, file) in pictures) colorFile(file)?.let { if (put("$DYNAMIC/$pkg/$name.png", it)) any = true }
                if (any) dynamic += pkg
            }
        }
        for ((keyword, files) in x.special) {
            if (!LibraryZip.SPECIAL.matches(keyword)) continue
            files.sortedBy { !Config.isColorId(it) }.firstNotNullOfOrNull { f -> picture(ctx, f, Config.isColorId(f), null, style) }
                ?.let { val _ = put("$keyword.png", it) }
        }
    }

    /**
     * The [dayIcons] of [x] as Huawei's and Honor's launchers show the day's ("calendar<d>.png"), all of them or none;
     * [icon]: the theme's icon for calendars.
     */
    private fun putDays(ctx: Context, x: PackExtras, style: Style, icon: LibIcon?, put: HwtTheme.Put) {
        val (target, days) = dayIcons(x, icon?.color == true) { installed(ctx, it) } ?: return
        val _ = put.all(days.mapIndexed { i, f ->
            "$DYNAMIC/$CALENDAR/calendar${i + 1}.png" to (picture(ctx, f, Config.isColorId(f), target, style) ?: return)
        })
    }

    /**
     * The calendar of [x] whose icons for each day of the month [CALENDAR] gets in a theme, and those: of the calendars
     * with all of them, one under a name Huawei's and Honor's themes give calendars first, then one of an app on this
     * phone ([installed]), then any; Monet ones only without colour ones, and not beside a colour icon ([color]).
     */
    internal fun dayIcons(x: PackExtras, color: Boolean, installed: (String) -> Boolean): Pair<String, List<String>>? {
        fun of(calendars: Map<String, List<String>>) = calendars.filter { (t, days) -> days.size == PackExtras.DAYS && CALENDAR in alsoAs(t) }
            .entries.minByOrNull { (t, _) ->
                val pkg = t.substringBefore('/')
                if (SystemApps.roleOfThemeName(pkg) != null) 0 else if (installed(pkg)) 1 else 2
            }?.toPair()
        return of(x.calendars) ?: if (color) null else of(x.monoCalendars)
    }

    /** [target]'s package, then the packages Huawei's and Honor's themes give that kind of system app (SystemApps). */
    private fun alsoAs(target: String): List<String> {
        val pkg = target.substringBefore('/')
        val role = SystemApps.roleOf(target) ?: return listOf(pkg)
        return (listOf(pkg) + role.theme.filter { Safe.target(it) == it && !it.endsWith("Activity") }).distinct()
    }

    /**
     * A theme's look for apps without an icon: fallback [f], or without one the phone's icon shape as the mask, as every
     * theme of Huawei's and Honor's has one: their launchers cut an adaptive icon, a theme's layers too, to nothing else.
     * Whether layers written into the theme show as they are (HwtTheme.layersShow).
     */
    private fun putLook(ctx: Context, f: PackExtras.Fallback?, put: HwtTheme.Put): Boolean {
        if (f != null) return putFallback(ctx, f, put)
        val plate = Previews.plate(ctx, HwtTheme.plateSide(HwtTheme.ICON_SIDE)) ?: return false
        return put.all(HwtTheme.shapeMask(Store.png(HwtPictures.boxed(plate, plate, HwtTheme.ICON_SIDE))))
    }

    /**
     * Fallback [f] as a theme's look for apps without an icon (HwtPictures.themeFallback), its plates' side theirs (at
     * least [HwtTheme.ICON_SIDE]): the plates in order, the mask, and the picture on top, which Huawei's launcher needs
     * for the plates to show. Whether layers show as they are under it.
     */
    private fun putFallback(ctx: Context, f: PackExtras.Fallback, put: (String, ByteArray) -> Boolean): Boolean {
        val backs = f.backs.take(LibraryZip.MAX_BACKS).mapNotNull(Store::color)
        val mask = f.mask?.let(Store::color)
        val upon = f.upon?.let(Store::color)
        val first = backs.firstOrNull() ?: mask ?: upon
        val side = maxOf(first?.width ?: 0, HwtTheme.ICON_SIDE).coerceAtMost(MAX_FALLBACK_SIDE)
        val t = HwtPictures.themeFallback(backs, mask, upon, f.scale, side) { Previews.plate(ctx, it) }
        t.backs.forEachIndexed { i, b -> val _ = put(String.format(Locale.ROOT, "icon_background_%02d.png", i + 1), b) }
        val _ = put("icon_mask.png", t.mask)
        val _ = put("icon_border.png", t.border)
        return t.layers
    }

    /**
     * Clock [clock]'s colour layers as Huawei's clock has them ("dynamic_icons/<pkg>/ic_deskclock_dial.png" and a picture
     * for each hand pointing at 12): the layers that don't turn drawn together as the dial, each hand the first layer of
     * its kind; a clock of Monet layers alone drawn in the wallpaper's colours as Monet icons are (monetClock), at size
     * [scale]. Whether it was written (not without an hour and a minute hand: Huawei's and Honor's launchers would not
     * turn it).
     */
    private fun putClock(ctx: Context, pkg: String, clock: PackExtras.Clock, style: Style, scale: Float, put: HwtTheme.Put): Boolean {
        fun monet() = monetClock(ctx, clock, scale)?.let { (dial, hands) -> putClock(pkg, clock, dial, hands, put) } == true
        if (clock.layers.isEmpty()) return monet()
        val read = clock.layers.mapNotNull { l -> Store.color(l.file)?.let { l to it } }
        val layers = read.map { (l, b) -> l.role to b }
        val hands = HANDS.mapNotNull { (role, file) -> layers.firstOrNull { it.first == role }?.let { Triple(role, file, it.second) } }
        // (Huawei's and Honor's launchers turn a clock only with its dial, hour hand and minute hand all there: without
        // them in colour, the Monet clock, when it has them.)
        if (hands.none { it.first == LibraryZip.ClockRole.HOUR } || hands.none { it.first == LibraryZip.ClockRole.MINUTE }) return monet()
        val side = layers.maxOf { maxOf(it.second.width, it.second.height) }
        // The layers that don't turn, drawn as one dial (a clear one when there are none: the hands alone); one already
        // the dial's size as it is (a theme's dial read back the same file, not one encoded again).
        val fixed = read.filter { !it.first.role.turns }
        val own = fixed.singleOrNull()?.takeIf { (_, f) -> !style.shaped && f.width == side && f.height == side }?.let { colorFile(it.first.file) }
        val dial = own ?: run {
            val b = HwtPictures.canvasLike(side, side, *fixed.map { it.second }.toTypedArray())
            val c = Canvas(b)
            val paint = Paint(Paint.FILTER_BITMAP_FLAG)
            for ((_, l) in fixed) c.drawBitmap(l, null, RectF(0f, 0f, side.toFloat(), side.toFloat()), paint)
            if (style.shaped) cutClock(ctx, b, hands.map { it.first to it.third })?.let { (face, turned) -> return putClock(pkg, clock, face, turned, put) }
            Store.png(b)
        }
        return putClock(pkg, clock, dial, hands.map { (role, _, b) -> role to HwtPictures.sized(b, side) }, put)
    }

    /**
     * A clock's [dial] cut to the phone's icon shape as a colour icon is ([cut]), and its [hands] placed as the dial's
     * picture then is: of the dial, the square about its middle, which launchers turn the hands about, that all of it
     * is in.
     */
    private fun cutClock(ctx: Context, dial: Bitmap, hands: List<Pair<LibraryZip.ClockRole, Bitmap>>): Pair<ByteArray, List<Pair<LibraryZip.ClockRole, Bitmap>>>? {
        val middle = dial.width / 2
        val r = IconRender.alphaBounds(dial, 200)
        val reach = maxOf(middle - r.left, r.right - middle, middle - r.top, r.bottom - middle)
        val face = cut(ctx, IconRender.whole(dial, Rect(middle - reach, middle - reach, middle + reach, middle + reach))) ?: return null
        val half = dial.width / 2f * HwtTheme.plateSide(face.width) / (2 * reach)
        val at = face.width / 2f
        return Store.png(face) to hands.map { (role, b) ->
            val out = HwtPictures.canvasLike(face.width, face.height, b)
            Canvas(out).drawBitmap(b, null, RectF(at - half, at - half, at + half, at + half), Paint(Paint.FILTER_BITMAP_FLAG))
            role to out
        }
    }

    /** A clock's [dial] and [hands] (each the dial's size, as [clock] shows them) as Huawei's clock has them, or nothing. */
    private fun putClock(pkg: String, clock: PackExtras.Clock, dial: ByteArray, hands: List<Pair<LibraryZip.ClockRole, Bitmap>>,
                         put: HwtTheme.Put): Boolean {
        val files = listOf("$DYNAMIC/$pkg/ic_deskclock_dial.png" to dial) + hands.map { (role, b) ->
            val degrees = when (role) {
                LibraryZip.ClockRole.HOUR -> 30f * clock.hour + clock.minute / 2f
                LibraryZip.ClockRole.MINUTE -> 6f * clock.minute
                else -> 6f * clock.second
            }
            "$DYNAMIC/$pkg/${HANDS.getValue(role)}.png" to Store.png(HwtPictures.hand(b, degrees))
        }
        // (The dial and its hands, or none: a launcher turns a clock only with all of them.)
        return put.all(files)
    }

    /**
     * Monet clock [clock] in the light theme's colours, as a Monet icon is drawn (Previews.themed): its layers that
     * don't turn on the themed plate as the dial, each hand (the first of its kind) in the plate's glyph colour, placed
     * as the dial's glyph is, all at size [scale]; null without an hour and a minute hand.
     */
    private fun monetClock(ctx: Context, clock: PackExtras.Clock, scale: Float): Pair<ByteArray, List<Pair<LibraryZip.ClockRole, Bitmap>>>? {
        val layers = clock.monoLayers.mapNotNull { l -> Store.mask(l.file)?.let { l.role to it } }
        val hands = HANDS.keys.mapNotNull { role -> layers.firstOrNull { it.first == role } }
        if (hands.none { it.first == LibraryZip.ClockRole.HOUR } || hands.none { it.first == LibraryZip.ClockRole.MINUTE }) return null
        val (w, h) = layers.first().second.let { it.width to it.height }
        val statics = createBitmap(w, h)
        val c = Canvas(statics)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        for ((role, b) in layers) if (!role.turns) c.drawBitmap(b, null, RectF(0f, 0f, w.toFloat(), h.toFloat()), paint)
        val face = monet(ctx, statics.toDrawable(ctx.resources), scale) ?: return null
        val fg = Previews.colors(ctx, false).second
        val box = HwtTheme.plateSide(HwtTheme.ICON_SIDE)
        val plate = Previews.plate(ctx, box) ?: return null
        val tinted = hands.map { (role, b) ->
            val glyph = IconRender.toAlpha8(IconRender.render(ctx, Previews.sized(b.toDrawable(ctx.resources), scale), box)) ?: return null
            role to HwtPictures.boxed(glyph, plate, HwtTheme.ICON_SIDE, color = fg)
        }
        return Store.png(face) to tinted
    }

    /**
     * Theme [base] written to [out] with library [lib]'s icons in place of its own and the ones it lacks added; the
     * rest of it as it is (HwtTheme.rewrite). An icon of the theme that looks as the library's would stays as it is,
     * with its layers and dynamic icons; an app whose icon the library's replaces gets the library's clock, calendar
     * background and other dynamic pictures in place of the theme's, and calendars' text the library's colours when
     * the theme keeps no calendar background of its own. [written]: HomeTint wrote icons into [base] before (what it left
     * out then goes in too: the phone's icon shape where the theme has no look for other apps, its calendar's days).
     * Returns the icons written.
     */
    @WorkerThread
    fun rewrite(ctx: Context, base: File, lib: LibraryRef, out: OutputStream, leftOut: (Int) -> Unit = {}, written: Boolean = false): Int =
        withLibrary(ctx, lib, Store.libraryIcons(lib.id), Store.packExtras(lib.id)) { f ->
            rewrite(ctx, base, chosen(Store.libraryIcons(lib.id)), Store.packExtras(lib.id), Style(lib, Store.config), out, null, leftOut, f, written)
        }

    /** One icon per app or activity (target -> its icons): the colour icon first, the Monet icon if its file is gone. */
    private fun chosen(icons: List<LibIcon>): Map<String, List<LibIcon>> {
        val chosen = LinkedHashMap<String, MutableList<LibIcon>>()
        for (icon in icons) {
            val t = icon.target ?: continue
            chosen.getOrPut(t) { ArrayList(2) } += icon
        }
        for (l in chosen.values) l.sortBy { !it.color }
        return chosen
    }

    /** [titles]: the theme's title and Chinese title from now on (null: as they are). */
    private fun rewrite(ctx: Context, base: File, chosen: Map<String, List<LibIcon>>, extras: PackExtras?, style: Style, out: OutputStream,
                        titles: Pair<String, String>?, leftOut: (Int) -> Unit = {}, library: File? = null, written: Boolean = false): Int {
        // By the name a theme gives an icon (package or class name).
        val byName = LinkedHashMap<String, List<LibIcon>>()
        val names = names(ctx, chosen)
        for ((name, named) in names) byName[name] = named.icons
        if (byName.isEmpty()) throw Libraries.NoIconsException()
        /**
         * The name of the library's icon the theme's icon [name] gives way to: its own; or, for an entry point of a
         * package the library has an icon for (not Phone's, which shares Contacts' package), the package's. Launchers
         * look up an entry point's name before its package's, so the theme's icon for one would stay in front.
         */
        fun keyOf(name: String): String? {
            if (name in byName) return name
            if (name.substringAfterLast('.').firstOrNull()?.isUpperCase() != true) return null
            var dot = name.lastIndexOf('.')
            while (dot > 0) {
                val pkg = name.substring(0, dot)
                if (names[pkg]?.app == true) {
                    return pkg.takeIf { SystemApps.roleOf("$pkg/$name")?.key != "dialer" || SystemApps.roleOf(pkg)?.key == "dialer" }
                }
                dot = name.lastIndexOf('.', dot - 1)
            }
            return null
        }
        fun drawn(name: String) = keyOf(name)?.let(byName::get)?.firstNotNullOfOrNull { i -> picture(ctx, i, style)?.let { i to it } }
        // (Each name drawn once: the icon written for it, or null when none could be; its picture kept until written.)
        val done = LinkedHashMap<String, LibIcon?>()
        val pictures = HashMap<String, ByteArray>()
        /** Whether there is a picture for [name]: the theme's icon of that name is replaced, its layers left out. */
        fun has(name: String): Boolean {
            if (name !in done) done[name] = drawn(name)?.also { pictures[name] = it.second }?.first
            return done[name] != null
        }
        fun named(name: String): ByteArray? = if (!has(name)) null else pictures.remove(name) ?: drawn(name)?.second
        // Whether layers show as they are under the theme's look for other apps, which stays: the library's go in only then.
        var layersShow = false
        // Whether the theme has no such look at all, as those HomeTint made without a fallback before it gave them the shape.
        var bare = false
        /**
         * How far [theirs] is from library icon [icon] ([picture]: as a theme has it, drawn when needed) when it looks as
         * it ([pixelDistance] of each picture and layer, summed: 0 for the same pixels); null when it doesn't.
         */
        fun distance(theirs: HwtTheme.ThemeIcon, icon: LibIcon, picture: () -> ByteArray?): Long? {
            if (theirs.picture == null && theirs.foreground == null && theirs.background == null) return null
            // (Where the theme's look alters layers, the library's icon goes in as its picture alone: the same picture alone
            // stays, and layers HomeTint wrote there before give way to it.)
            val flat = theirs.foreground == null && theirs.background == null
            // (One layer alone isn't written, [putLayers]: the picture alone is the library's icon then.)
            val layers = if (icon.color && (layersShow || !flat)) extras?.layers?.get(icon.file)
                ?.takeIf { !flat || (it.foreground != null && it.background != null) } else null
            if (written && !layersShow && layers != null) return null
            var sum = theirs.picture?.let { t -> pixelDistance(t, picture() ?: return null) ?: return null } ?: 0L
            for ((t, mine) in listOf(theirs.foreground to layers?.foreground, theirs.background to layers?.background)) {
                if ((t == null) != (mine == null)) return null
                if (t != null && mine != null) sum += pixelDistance(t, colorFile(mine) ?: return null) ?: return null
            }
            return sum
        }
        /** Whether [theirs] looks as library icon [icon] ([distance]). */
        fun looksAs(theirs: HwtTheme.ThemeIcon, icon: LibIcon, picture: () -> ByteArray?): Boolean = distance(theirs, icon, picture) != null
        /**
         * Whether the theme's icon [name] ([theirs]) looks as the library's would: then the theme's own files stay. Under
         * a name the library has no icon of its own for, one of Huawei's or Honor's for a kind of system app, an icon
         * that looks as the library's for any app of that kind stays too: the theme had two of them (as Honor's Email
         * and Android's), the library one for this phone's app, and the other would otherwise take its place.
         */
        fun sameAsLibrary(name: String, theirs: HwtTheme.ThemeIcon): Boolean {
            if (!has(name)) return false
            val icon = done[name] ?: return false
            if (looksAs(theirs, icon) { pictures[name] ?: drawn(name)?.second }) return true
            val role = SystemApps.roleOfThemeName(name)?.takeIf { names[name]?.app == false } ?: return false
            return chosen.any { (target, icons) ->
                SystemApps.roleOf(target) == role && icons.any { i -> i !== icon && looksAs(theirs, i) { picture(ctx, i, style) } }
            }
        }
        /**
         * [sameAsLibrary], and for an entry point's icon in place of its package's, whether the package's stays; one of
         * a package the theme has no icon of its own for (or one too large to compare) stays when it looks as the
         * library's for the package.
         */
        val asked = HashSet<String>()
        val stays = HashSet<String>()
        fun unchanged(name: String, theirs: HwtTheme.ThemeIcon): Boolean {
            // An entry point's icon in place of the package's stays with the package's (asked first): the theme's own
            // icon for one of the package's entry points (Honor's SIM 2 toolkit) is not the library's to replace then.
            keyOf(name)?.takeIf { it != name }?.let { pkg -> return if (pkg in asked) pkg in stays else sameAsLibrary(pkg, theirs) }
            asked += name
            return sameAsLibrary(name, theirs).also { if (it) stays += name }
        }
        val survey = LibraryZip.open(base).use { z -> HwtTheme.survey(z, REWRITE_BUDGET, { keyOf(it) != null }, {
            layersShow = HwtPictures.layersShow(it)
            bare = !it.plates && it.mask == null && it.border == null
        }, ::unchanged) }
        val kept = survey.kept
        for (k in kept) pictures.remove(k)
        /** Whether the theme's files for [name] give way to the library's: it has an icon for it, not the theme's own. */
        fun open(name: String) = name !in kept && has(name)
        // Packages whose layers go (the theme's and the library's): one of their entry points gets the library's picture
        // without layers of its own, which they would stand in front of (packagesOfEntryPoints).
        val entryPackages = packagesOfEntryPoints(chosen)
        val flatPackages = HashMap<String, Boolean>()
        fun dropsLayers(pkg: String): Boolean = flatPackages.getOrPut(pkg) {
            entryPackages.any { (name, p) ->
                p == pkg && open(name) && done[name]?.let { layersShow && it.color && extras?.layers?.containsKey(it.file) == true } != true
            }
        }
        // Calendars' text in the library's colours when its calendar backgrounds take the place of every one the theme has.
        val text = extras?.calendarText?.takeIf { t ->
            !t.isEmpty && survey.calendars.all(::open) && extras.dateBackgrounds.keys.any { target -> alsoAs(target).any(::open) }
        }
        /**
         * The theme's own icon of a kind of system app that [name] (the theme lacks it: another of Huawei's and Honor's
         * names for that kind, or this phone's app of that kind) gets too: a kept one that looks as the library's icon
         * for [name]. Written as the theme has it, so the names read as one icon again (HwtTheme.copies) and nothing of
         * it is drawn anew.
         */
        fun theirsFor(name: String): HwtTheme.ThemeIcon? {
            val role = SystemApps.roleOfThemeName(name) ?: SystemApps.roleOf(name) ?: return null
            val icon = byName[name]?.firstOrNull() ?: return null
            // The closest (a theme may have two that differ by a rounding, as Rebirth's Android and Honor clocks), then by
            // name: the one the library's icon was made of, not whichever the survey met first.
            return survey.keptSystem.entries.sortedBy { it.key }.mapNotNull { (k, theirs) ->
                if (SystemApps.roleOfThemeName(k) != role) null
                else distance(theirs, icon) { pictures[name] ?: drawn(name)?.second }?.let { it to theirs }
            }.minByOrNull { it.first }?.second
        }
        val asTheirs = HashSet<String>()
        // (Those written as the theme's own layers alone, without a picture.)
        val layersOnly = HashSet<String>()
        val r = LibraryZip.open(base).use { z ->
            HwtTheme.rewrite(z, out, REWRITE_BUDGET, { if (it in kept) null else named(it) }, ::open, titles, text, ::dropsLayers, library) { put ->
                // (Its other apps' icons are cut to nothing then: the phone's icon shape, as a theme made now has it.)
                if (written && bare) { val _ = putLook(ctx, null, put) }
                for (name in byName.keys) {
                    if (name in kept || (name in done && name !in pictures)) continue
                    val theirs = theirsFor(name)
                    if (theirs == null) {
                        named(name)?.let { val _ = put("$name.png", it) }
                        continue
                    }
                    var any = false
                    if (theirs.picture == null) layersOnly += name
                    theirs.picture?.let { if (put("$name.png", it)) any = true }
                    // (Both layers or neither: one alone draws a bare foreground or a blank plate.)
                    if (!dropsLayers(name) && put.all(listOfNotNull(theirs.foreground?.let { "$name/foreground.png" to it },
                            theirs.background?.let { "$name/background.png" to it }))) any = true
                    if (any) asTheirs += name
                    pictures.remove(name)
                }
                // The layers of the icons written (the theme's own of those left out).
                if (layersShow) for ((name, icon) in done.entries.toList()) {
                    if (name !in kept && name !in asTheirs && icon?.color == true && !dropsLayers(name)) putLayers(extras, icon.file, name, put)
                }
                // Their clocks, calendars' backgrounds and other dynamic pictures (the theme's own of those left out).
                extras?.let { putExtras(ctx, it, style, byName[CALENDAR]?.firstOrNull(), put, ::open) }
                // (A calendar whose icon HomeTint wrote before, without its days: them too, where the theme has none.)
                if (written && CALENDAR in kept && CALENDAR !in survey.calendars) extras?.let { putDays(ctx, it, style, byName[CALENDAR]?.firstOrNull(), put) }
            }
        }
        val n = r.replaced + r.added + kept.size
        if (n == 0) throw Libraries.NoIconsException()
        // (Icons for an app that did not fit: their picture refused, or their layers when they have no picture.)
        val left = byName.keys.count { name ->
            names[name]?.app != false && ("$name.png" in r.refused || (name in layersOnly && "$name/foreground.png" in r.refused))
        }
        if (left > 0) leftOut(left)
        return n
    }

    /**
     * The previews that show icons: the icons' and those the theme apps list a theme by (Honor's the cover, Huawei's
     * the lock screen's, in landscape on a tablet its landscape one); the widgets' show the wallpaper.
     */
    private val WITH_ICONS = setOf("preview/cover.jpg", "preview/icon_small.jpg", "preview/icon_small_1.jpg", "preview/preview_icons_0.jpg",
        "preview/preview_unlock_0.jpg", "preview/preview_land_icons_0.jpg", "preview/preview_land_unlock_0.jpg")

    /** File name for library [lib]'s theme (plain ASCII; today's date when its name has none; ".hnt" on an Honor phone). */
    fun fileName(ctx: Context, lib: LibraryRef): String =
        HwtTheme.fileName(lib.name, java.text.SimpleDateFormat("yyyyMMdd", Locale.ROOT).format(java.util.Date()), HwtThemes.extension(ctx))

    /**
     * [icon] as a theme's icon (PNG): a colour icon as [colorIcon] has it or cut to the phone's icon shape ([cut]), a Monet
     * icon on the themed plate ([monet]), as [style] says.
     */
    private fun picture(ctx: Context, icon: LibIcon, style: Style): ByteArray? = picture(ctx, icon.file, icon.color, icon.target, style)

    private fun picture(ctx: Context, file: String, color: Boolean, target: String?, style: Style): ByteArray? {
        if (color && !style.shaped) return colorIcon(file)
        val b = (if (color) Store.color(file)?.let { cut(ctx, it) } else Store.mask(file)?.let { monet(ctx, it.toDrawable(ctx.resources), style.scale(target)) })
            ?: return if (color) colorIcon(file) else null
        return Store.png(b).also { b.recycle() }
    }

    /**
     * Monet [glyph] at size [scale] on the themed plate, with an icon's room around it (HwtPictures.boxed), in the light
     * theme's colours (as the theme's stamp counts them: HwtThemes.stamp).
     */
    private fun monet(ctx: Context, glyph: Drawable, scale: Float): Bitmap? {
        val box = HwtTheme.plateSide(HwtTheme.ICON_SIDE)
        // (All over the plate, as a clock's hands are.)
        val b = Previews.themed(ctx, Previews.sized(glyph, scale), box, dark = false, fit = false) ?: return null
        return HwtPictures.boxed(b, Previews.plate(ctx, box) ?: return null, HwtTheme.ICON_SIDE).also { b.recycle() }
    }

    /**
     * Colour picture [image] cut to the phone's icon shape as Previews.colorIcon shows it, at about its own side (at least
     * [HwtTheme.ICON_SIDE]; in steps of 64, as each side's shape is kept).
     */
    private fun cut(ctx: Context, image: Bitmap): Bitmap? {
        val side = maxOf(HwtTheme.ICON_SIDE, (maxOf(image.width, image.height) + 63) / 64 * 64)
        val plate = Previews.plate(ctx, HwtTheme.plateSide(side)) ?: return null
        return HwtPictures.boxed(IconRender.cutToShape(image, plate), plate, side)
    }

    /**
     * How far pictures [a] and [b] are apart when they look the same, null when they don't: the same size, and each
     * pixel as drawn (its colour times its alpha, in their colour space when they share one) within 1 of the other's (a picture read and written again may round
     * so; a transparent pixel's colour is lost). The distance: how much their channels differ, summed.
     */
    private fun pixelDistance(a: ByteArray, b: ByteArray): Long? {
        if (a contentEquals b) return 0
        // (Sizes first, from the headers: pictures of different sizes, or too large to be icons, are not decoded.)
        fun size(p: ByteArray) = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            .also { BitmapFactory.decodeByteArray(p, 0, p.size, it) }.let { it.outWidth to it.outHeight }
        val sa = size(a)
        if (sa != size(b) || sa.first !in 1..Libraries.MAX_IMAGE_SIDE || sa.second !in 1..Libraries.MAX_IMAGE_SIDE) return null
        val x = BitmapFactory.decodeByteArray(a, 0, a.size) ?: return null
        val y = BitmapFactory.decodeByteArray(b, 0, b.size) ?: return null.also { x.recycle() }
        try {
            if (x.width != y.width || x.height != y.height) return null
            // In one colour space (a theme's Display P3 pictures), its own values as drawn (premultiplied): read as sRGB's
            // a colour outside sRGB would be cut, and a step of 1 could round to 2.
            if (x.config == Bitmap.Config.ARGB_8888 && y.config == Bitmap.Config.ARGB_8888 && x.colorSpace == y.colorSpace) {
                val ba = java.nio.ByteBuffer.allocate(x.byteCount).also { x.copyPixelsToBuffer(it) }.array()
                val bb = java.nio.ByteBuffer.allocate(y.byteCount).also { y.copyPixelsToBuffer(it) }.array()
                if (ba.size != bb.size) return null
                var sum = 0L
                for (i in ba.indices) {
                    val d = kotlin.math.abs((ba[i].toInt() and 0xFF) - (bb[i].toInt() and 0xFF))
                    if (d > 1) return null
                    sum += d
                }
                return sum
            }
            val w = x.width
            val pa = IntArray(w)
            val pb = IntArray(w)
            var sum = 0L
            fun drawn(c: Int, shift: Int) = ((c ushr shift) and 0xFF) * (c ushr 24) / 255
            for (row in 0 until x.height) {
                x.getPixels(pa, 0, w, 0, row, w, 1)
                y.getPixels(pb, 0, w, 0, row, w, 1)
                for (i in 0 until w) {
                    val p = pa[i]
                    val q = pb[i]
                    if (p == q) continue
                    val alpha = kotlin.math.abs((p ushr 24) - (q ushr 24))
                    if (alpha > 1) return null
                    sum += alpha
                    for (shift in intArrayOf(16, 8, 0)) {
                        val d = kotlin.math.abs(drawn(p, shift) - drawn(q, shift))
                        if (d > 1) return null
                        sum += d
                    }
                }
            }
            return sum
        } finally {
            x.recycle()
            y.recycle()
        }
    }

    /** Colour file [file] as it is stored (PNG); null when it is gone. */
    private fun colorFile(file: String): ByteArray? =
        if (!Config.isColorId(file)) null else File(Store.colorsDir, "$file.png").takeIf { it.isFile }?.let { runCatching { it.readBytes() }.getOrNull() }

    /** Colour icon [file] as a theme's icon: as it is when at least [HwtTheme.ICON_SIDE] a side, a smaller one scaled up to it. */
    private fun colorIcon(file: String): ByteArray? {
        val bytes = colorFile(file) ?: return null
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
        if (o.outWidth <= 0 || o.outHeight <= 0) return null
        if (minOf(o.outWidth, o.outHeight) >= HwtTheme.ICON_SIDE) return bytes
        val b = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
        return Store.png(HwtPictures.sized(b, HwtTheme.ICON_SIDE))
    }

    /** A picture of [w] × [h]: a diagonal gradient from [from] to [to], [icons] in a grid in its middle. */
    private fun picture(w: Int, h: Int, from: Int, to: Int, icons: List<Bitmap>): Bitmap {
        val b = createBitmap(w, h)
        val c = Canvas(b)
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), Paint().apply { shader = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(), from, to, Shader.TileMode.CLAMP) })
        if (icons.isEmpty()) return b
        // Four columns on a portrait picture, as a home screen has; a wide one has as many as fit three rows.
        val cols = if (w >= h) ((icons.size + 2) / 3).coerceIn(1, 6) else 4
        val rows = minOf((icons.size + cols - 1) / cols, if (w >= h) 3 else 6)
        val cell = minOf(w * 0.85f / cols, h * 0.85f / rows)
        val side = cell * 0.72f
        val left = (w - cell * cols) / 2
        val top = (h - cell * rows) / 2
        val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        for ((i, icon) in icons.take(cols * rows).withIndex()) {
            val x = left + (i % cols) * cell + (cell - side) / 2
            val y = top + (i / cols) * cell + (cell - side) / 2
            c.drawBitmap(icon, null, RectF(x, y, x + side, y + side), paint)
        }
        return b
    }

    private fun jpeg(b: Bitmap): ByteArray = ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray().also { b.recycle() }
}

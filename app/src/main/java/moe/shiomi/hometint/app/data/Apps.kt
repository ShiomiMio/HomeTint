// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import android.content.ComponentName
import android.content.Context
import android.content.pm.ActivityInfo
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.InsetDrawable
import android.os.LocaleList
import android.os.Process
import android.os.SystemClock
import android.util.LruCache
import androidx.annotation.WorkerThread
import androidx.core.graphics.createBitmap
import androidx.core.graphics.drawable.toDrawable
import androidx.core.graphics.get
import androidx.core.graphics.scale
import java.text.Collator
import java.time.LocalDate
import java.util.Locale
import moe.shiomi.hometint.app.Edition
import moe.shiomi.hometint.app.LauncherBridge
import moe.shiomi.hometint.app.LauncherShape
import moe.shiomi.hometint.app.NightMode
import moe.shiomi.hometint.app.UiPrefs
import moe.shiomi.hometint.core.AdaptiveDraw
import moe.shiomi.hometint.core.ColorLook
import moe.shiomi.hometint.core.IconRender
import moe.shiomi.hometint.core.Keys
import moe.shiomi.hometint.core.Resolver
import moe.shiomi.hometint.core.Rules

data class AppEntry(val component: ComponentName, val label: String, val info: ActivityInfo, val lai: LauncherActivityInfo) {
    val pkg: String get() = component.packageName
    val activityTarget: String get() = component.packageName + "/" + component.className
}

object Apps {
    @Volatile
    private var cache: List<AppEntry>? = null

    /** The languages the cached list's names are in. */
    @Volatile
    private var locales: LocaleList? = null

    /** Package-change sequence the cached list was made at. */
    @Volatile
    private var sequence = -1

    @WorkerThread
    fun load(ctx: Context, refresh: Boolean = false): List<AppEntry> {
        // Apps installed or removed since: getChangedPackages is cheap and null when nothing changed.
        val changed = runCatching { ctx.packageManager.getChangedPackages(maxOf(sequence, 0)) }.getOrNull()
        if (changed != null) {
            sequence = changed.sequenceNumber
            // (The launcher was given the icons of the apps there were.)
            Store.appsChanged()
        }
        // (Another language chosen, for the phone or in Settings: other names, in another order.)
        val now = ctx.resources.configuration.locales
        cache?.let { if (!refresh && changed == null && locales == now) return it }
        val la = ctx.getSystemService(LauncherApps::class.java)
        val collator = Collator.getInstance()
        val list = la.getActivityList(null, Process.myUserHandle())
            .map { AppEntry(it.componentName, it.label.toString(), it.activityInfo, it) }
            .sortedWith { a, b -> collator.compare(a.label, b.label) }
        cache = list
        locales = now
        return list
    }

    fun cached(): List<AppEntry>? = cache

    /** Rule key for an app: the package, or package/activity when the package has several launcher entries. */
    fun targetOf(entry: AppEntry): String {
        val all = cache ?: return entry.pkg
        return if (all.count { it.pkg == entry.pkg } > 1) entry.activityTarget else entry.pkg
    }

    /** The entry points of app [pkg] in the launcher, as settings are kept under ([withOwn]). */
    fun entriesOf(pkg: String): List<String> = cache.orEmpty().filter { it.pkg == pkg }.map { it.activityTarget }

    fun ruleFor(c: Config, entry: AppEntry): Pair<String, AppRule?> {
        val key = targetOf(entry)
        return key to (c.rules[entry.activityTarget] ?: c.rules[entry.pkg])
    }

    /** Where app [pkg] is installed (its APK's path: another one after every update); null when it isn't. */
    fun place(ctx: Context, pkg: String): String? = runCatching { ctx.packageManager.getApplicationInfo(pkg, 0).sourceDir }.getOrNull()
}

/** Home-screen previews rendered exactly like the hook does (framework shape, same resolver). */
object Previews {
    /** A picture, and when the launcher was asked for it (null: drawn here, which holds for good): see [load]. */
    private class Kept(val bitmap: Bitmap, val taken: Long?)

    private val cache = object : LruCache<String, Kept>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Kept) = value.bitmap.allocationByteCount
    }
    private val plates = HashMap<String, Bitmap>()

    /** The app is in the background and the system wants memory: pictures are drawn again when they are next shown. */
    fun trim() {
        cache.evictAll()
        synchronized(plates) { plates.clear() }
    }

    /** [pack]: the glyph is the monochrome layer of the launcher's icon pack (LauncherPackGlyph), [source] what it stands in for. */
    class Result(val bitmap: Bitmap?, val source: Resolver.Source, val pack: Boolean = false)

    /** Whether the phone is in dark mode. */
    fun dark(ctx: Context) =
        ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES

    /** Whether this app shows itself dark (its own Theme setting, else the phone's mode): what its previews are drawn in. */
    fun shownDark(ctx: Context) = when (UiPrefs.night) {
        NightMode.SYSTEM -> dark(ctx)
        NightMode.LIGHT -> false
        NightMode.DARK -> true
    }

    /** Background / foreground of themed icons in light or [dark] mode, as the launcher picks them from the system palette. */
    fun colors(ctx: Context, dark: Boolean): Pair<Int, Int> = moe.shiomi.hometint.app.Theming.wallpaperPalette(ctx)?.let {
        if (dark) it.neutral1_800 to it.accent1_100 else it.accent1_100 to it.neutral2_700
    } ?: if (dark) {
        ctx.getColor(android.R.color.system_neutral1_800) to ctx.getColor(android.R.color.system_accent1_100)
    } else {
        ctx.getColor(android.R.color.system_accent1_100) to ctx.getColor(android.R.color.system_neutral2_700)
    }

    /**
     * What every preview depends on beside the settings: the day and the language (calendars), the screen's density, the
     * phone's mode, the launcher's plate, its pack's shape (OriginOS), the icon packs drawn from, as installed, and the
     * colours. The same text while all of it is.
     */
    @WorkerThread
    fun surroundings(ctx: Context): String = listOf(
        LocalDate.now(), Locale.getDefault(), ctx.resources.displayMetrics.densityDpi, dark(ctx),
        LauncherShape.plate(ctx)?.generationId, PackShape.preview(ctx)?.id,
        LauncherPackGlyph.chosen(ctx), Store.config.launcherPack.takeIf { it.isNotEmpty() }?.let { it to Apps.place(ctx, it) },
        colors(ctx, false), colors(ctx, true),
    ).toString()

    /** The colours of a theme's own pictures (its wallpaper and covers), from one corner to the other. */
    fun gradient(ctx: Context): Pair<Int, Int> = moe.shiomi.hometint.app.Theming.wallpaperPalette(ctx)?.let { it.accent1_100 to it.accent3_200 }
        ?: (ctx.getColor(android.R.color.system_accent1_100) to ctx.getColor(android.R.color.system_accent3_200))

    @WorkerThread
    fun plate(ctx: Context, size: Int): Bitmap? {
        // (Where the launcher cuts a pack's icons to the pack's shape, the chosen pack's: OriginOS.)
        val packShape = PackShape.preview(ctx)
        // (Another pack chosen in vivo's launcher: icons drawn in the former one's shape are dropped.)
        val shapeId = packShape?.id ?: ""
        val before = lastShape
        lastShape = shapeId
        if (before != null && before != shapeId) cache.evictAll()
        val reported = if (packShape == null) LauncherShape.plate(ctx) else null
        val key = "$size/${reported?.generationId}/${packShape?.id}"
        synchronized(plates) { plates[key]?.let { return it } }
        val argb = packShape?.plate(size) ?: reported?.scale(size, size) ?: IconRender.render(ctx, null, size)
        val p = IconRender.toAlpha8(argb) ?: return null
        synchronized(plates) { plates[key] = p }
        return p
    }

    /**
     * The Monet glyph size of target [target] ("package/class" or a package; null for an icon of no app) in config [c]:
     * the global size times the app's own, as Resolver.resolve sizes an app's Monet icon.
     */
    fun glyphScale(c: Config, target: String?): Float =
        c.scale * ((target?.let { c.rules[it] ?: c.rules[it.substringBefore('/')] })?.scale ?: 1f)

    /** [glyph] at size [scale] about the middle, as Resolver sizes an app's Monet icon. */
    fun sized(glyph: Drawable, scale: Float): Drawable = if (scale == 1f) glyph else InsetDrawable(glyph, (1f - scale) / 2f)

    /**
     * A glyph drawn on the themed plate, in the launcher's colours or [own] (background, glyph); [fit]: where in the plate
     * the launcher puts it (LauncherShape.room), else all over it.
     */
    @WorkerThread
    fun themed(ctx: Context, glyph: Drawable?, size: Int, dark: Boolean = shownDark(ctx), own: Pair<Int, Int>? = null, fit: Boolean = own == null): Bitmap? {
        if (glyph == null) return null
        LauncherShape.plate(ctx) // loads the reported glyph scale before the first render
        val drawn = IconRender.render(ctx, glyph, size)
        // (An icon pack's own goes all over the shape, as the launcher draws it.)
        val room = if (fit) LauncherShape.room(ctx) else null
        val placed = if (room == null || drawn == null) drawn else createBitmap(size, size).also {
            val to = RectF(room.left * size, room.top * size, room.right * size, room.bottom * size)
            Canvas(it).drawBitmap(drawn, null, to, Paint(Paint.FILTER_BITMAP_FLAG))
        }
        val mask = IconRender.toAlpha8(placed) ?: return null
        val plate = plate(ctx, size) ?: return null
        val (bg, fg) = own ?: colors(ctx, dark)
        return IconRender.compose(plate, mask, bg, fg)
    }

    /** [entry]'s Monet icon; [own]: in these colours (background, glyph), an icon pack's own. */
    @WorkerThread
    fun forApp(
        ctx: Context, entry: AppEntry, rules: Rules, size: Int, dark: Boolean = shownDark(ctx), launcher: Boolean = true, own: Pair<Int, Int>? = null,
    ): Result {
        val r = Resolver.resolve(ctx, entry.component, entry.info, rules, Store.localFiles)
        // (On this launcher ([launcher]): its icon pack's monochrome layer, where the module puts it before a generated
        // glyph. Not for what is made of the glyph: libraries, other systems' themes.)
        if (launcher) LauncherPackGlyph.glyph(ctx, entry, rules, r.source, r.scale)?.let { return Result(themed(ctx, it, size, dark, own), r.source, pack = true) }
        // (The day's date, as HyperOsIcons has the launcher write it.)
        if (launcher && own == null) HyperOsIcons.monetCalendar(ctx, entry, r.source, size, dark, r.scale)?.let {
            return Result(BitmapFactory.decodeByteArray(it.still, 0, it.still.size), r.source)
        }
        return Result(themed(ctx, r.glyph, size, dark, own), r.source)
    }

    /**
     * The colour icon the launcher shows for [entry] (drawer, search, recents; the home screen where it has no Monet
     * icon): the one [colors] gives it (Store.colorMap: "file:shape[:dark]", "-" for the system's own), in dark mode
     * with [dark] (its picture for dark mode, when it has one), drawn as the launcher draws it (colorPicture; [launcher]
     * false: as an icon pack without a look of its own has it); else its own icon. [c]: the settings [colors] are of.
     */
    @WorkerThread
    fun colorIcon(
        ctx: Context, entry: AppEntry, colors: Map<String, String>, size: Int, dark: Boolean = shownDark(ctx), launcher: Boolean = true,
        c: Config = Store.config,
    ): Bitmap? {
        val given = colors[entry.activityTarget] ?: colors[entry.pkg]
        val spec = given?.takeIf { it != "-" }?.split(':') ?: return ownIcon(ctx, entry, size, system = given != null)
        // (A picture for dark mode that can't be read: the icon, as the launcher draws it then.)
        val image = (spec.getOrNull(2)?.takeIf { dark }?.let(Store::color) ?: Store.color(spec[0])) ?: return ownIcon(ctx, entry, size, system = false)
        return colorPicture(ctx, image, size, spec.getOrNull(1) == "system", launcher, c)
    }

    /**
     * A library's colour picture [image] as an icon (IconRender.renderColor): cut to the system shape ([shaped]), or kept as
     * made in the square an icon covers. As the [launcher] draws it: in the shape and at the size set for all of them ([c]).
     */
    @WorkerThread
    fun colorPicture(ctx: Context, image: Bitmap, size: Int, shaped: Boolean, launcher: Boolean = true, c: Config = Store.config): Bitmap? {
        if (launcher) dressed(ctx, image, size, shaped, c)?.let { return it.picture }
        val plate = plate(ctx, size)
        return IconRender.renderColor(ctx, image, size, shaped, plate?.let { IconRender.opaqueSquare(it) }, plate)
    }

    /**
     * A colour icon in the shape and at the size set for all of them: its [picture], where in it the library's picture went
     * ([place]: the hands of a clock go there too), whether it has a shape ([inShape]) and the size of a [text] on it.
     */
    internal class Dressed(val picture: Bitmap, val place: RectF, val inShape: Boolean, val text: Float)

    /**
     * [image] as [Dressed]; null when neither a shape nor a size is set ([c]), or neither holds on the launcher here. [fit]:
     * for one of several pictures of an icon.
     */
    @WorkerThread
    internal fun dressed(ctx: Context, image: Bitmap, size: Int, shaped: Boolean, c: Config = Store.config, fit: ColorLook.Fit? = null): Dressed? {
        val look = (if (looksHere(c)) c.colorLook() else null) ?: return null
        val plate = plate(ctx, size)
        val place = plate?.let { IconRender.opaqueSquare(it) } ?: Rect(0, 0, size, size)
        val drawn = look.placed(image, place.width(), shaped, fit) { plate?.let(ColorLook::trimmed) }
        val out = createBitmap(size, size).also { IconRender.drawAt(Canvas(it), drawn.picture, place.left, place.top, null) }
        val at = drawn.place(image.width, image.height).apply { offset(place.left.toFloat(), place.top.toFloat()) }
        return Dressed(out, at, drawn.inShape, drawn.text)
    }

    /**
     * The largest size that still changes a colour icon ([colors], as for colorIcon) of one of [apps], in light or dark mode:
     * until its picture reaches the edge (ColorLook). [go] is asked before each is read.
     */
    @WorkerThread
    fun largest(apps: List<AppEntry>, colors: Map<String, String>, go: () -> Unit = {}): Float {
        var most = 1f
        for (given in apps.mapNotNullTo(LinkedHashSet()) { colors[it.activityTarget] ?: colors[it.pkg] }) {
            val spec = given.takeIf { it != "-" }?.split(':') ?: continue
            // (Cut to the system's shape: it fills its place.)
            if (spec.getOrNull(1) == "system") continue
            for (file in listOfNotNull(spec[0], spec.getOrNull(2)?.takeIf { it.isNotEmpty() })) {
                go()
                most = maxOf(most, Store.color(file)?.let(ColorLook::reach) ?: 1f)
                if (most >= Keys.MAX_SCALE) return Keys.MAX_SCALE
            }
        }
        // (Whole percents, as the slider has them.)
        return kotlin.math.floor(most * 100f) / 100f
    }

    /** Whether HomeTint draws the colour icons on the launcher here itself, so that a shape and a size for all of them hold (Config.colorLook). */
    fun looksHere(c: Config = Store.config): Boolean = shapesHere || Edition.MODULE && HyperOsIcons.supported && c.systemIcons

    /** Whether every colour icon has one shape on the launcher here: what each library says about it doesn't show then. */
    fun oneShape(c: Config = Store.config): Boolean = (c.colorShape != null || c.fillShape) && looksHere(c)

    /** [entry]'s icon in a colour icon pack that changes its icons ([look]), as the pack has it; one it has none for as [colorIcon]. */
    @WorkerThread
    internal fun packIcon(ctx: Context, entry: AppEntry, colors: Map<String, String>, look: PackLook, size: Int, dark: Boolean = shownDark(ctx)): Bitmap? {
        val spec = (colors[entry.activityTarget] ?: colors[entry.pkg])?.takeIf { it != "-" }?.split(':')
        val image = spec?.let { (it.getOrNull(2)?.takeIf { dark }?.let(Store::color)) ?: Store.color(it[0]) } ?: return colorIcon(ctx, entry, colors, size, dark, launcher = false)
        return look.draw(image, size, spec.getOrNull(1) == "system") { plate(ctx, size) }
    }

    /** Whether the module draws the colour icons in this phone's launcher. */
    private val shapesHere by lazy { Edition.MODULE && moe.shiomi.hometint.app.Launchers.drawsColor() }

    /** Whether the module works in Pixel's or AOSP's Launcher3 here, which reads no icon packs. */
    private val launcher3 by lazy { Edition.MODULE && moe.shiomi.hometint.app.Launchers.current() in Keys.NO_ICON_PACKS }

    /**
     * [entry]'s icon where HomeTint has no colour icon for it ([system]: set to the system's own icon): as the launcher
     * shows it, or the app's own icon where that is what the launcher shows, or will (see [fromLauncher]).
     */
    @WorkerThread
    private fun ownIcon(ctx: Context, entry: AppEntry, size: Int, system: Boolean): Bitmap? =
        if (Edition.MODULE && fromLauncher(launcher3, system, Store.config.launcherPack.isNotEmpty(), given(entry))) drawerIcon(ctx, entry, size)
        else appIcon(ctx, entry, size)

    /**
     * Whether an app HomeTint has no colour icon for is shown as the launcher's icon cache has it. Not while that is
     * the picture of another choice than the one looked at: HomeTint's own colour icon, or an icon of the [pack] HomeTint
     * draws there, which an app set to the [system]'s icon is left out of ([given]: what is set now). On [launcher3] the
     * app's own icon is the answer, known before the launcher has drawn it again, except where HomeTint draws the pack.
     */
    internal fun fromLauncher(launcher3: Boolean, system: Boolean, pack: Boolean, given: String?): Boolean = when {
        given != null && given != "-" -> false
        launcher3 -> pack && !system
        else -> !(pack && system && given == null)
    }

    /** The colour icons set now (Store.colorMap), with the revision they are of. */
    @Volatile
    private var colorsNow: Pair<Long, Map<String, String>>? = null

    /** The colour icon HomeTint gives [entry] in the launcher now, as [colorIcon] takes it ("-": the system's own); null: none set. */
    @WorkerThread
    private fun given(entry: AppEntry): String? {
        val revision = Store.revision
        val now = colorsNow?.takeIf { it.first == revision }?.second ?: Store.colorMap(Store.config, null).also { colorsNow = revision to it }
        return now[entry.activityTarget] ?: now[entry.pkg]
    }

    /**
     * The drawer icon as the launcher shows it (ART+, redraws), taken from its icon cache through the module. Without
     * the module the app's original icon, read from its resources (Resolver.rawIcon): what the framework hands this
     * process can be a themed or icon-pack copy (One UI icon themes, Huawei/Honor themes, vivo icon packs).
     */
    @WorkerThread
    fun drawerIcon(ctx: Context, entry: AppEntry, size: Int): Bitmap? {
        if (Edition.MODULE) {
            launcherAsked.set(true)
            LauncherBridge.drawerIcon(ctx, entry.activityTarget)?.let {
                return shaped(ctx, if (it.width == size && it.height == size) it else it.scale(size, size))
            }
        }
        return appIcon(ctx, entry, size)
    }

    /** The app's original icon, from its resources; on [launcher3] one without layers on a white plate, as that launcher shows it. */
    @WorkerThread
    private fun appIcon(ctx: Context, entry: AppEntry, size: Int): Bitmap? {
        // (An archived app has no resources: the picture the system keeps of it fills the icon.)
        val d = Resolver.rawIcon(ctx.packageManager, entry.info)?.let { if (it is AdaptiveIconDrawable || !launcher3) it else plated(it) }
            ?: runCatching { entry.lai.getIcon(ctx.resources.displayMetrics.densityDpi) }.getOrNull() ?: return null
        return shaped(ctx, createBitmap(size, size).also { b -> AdaptiveDraw.draw(d, Canvas(b), size, null) })
    }

    /** The longer side Launcher3 draws an icon without layers at, of the 108 dp its plate has (BaseIconFactory.LEGACY_ICON_SCALE). */
    private const val PLATED = 0.3765f

    /** Icon [d], one without layers, on the white plate Launcher3 puts it on, its proportions kept (BaseIconFactory.wrapIntoSquareDrawable). */
    private fun plated(d: Drawable): Drawable {
        val w = d.intrinsicWidth.coerceAtLeast(1)
        val h = d.intrinsicHeight.coerceAtLeast(1)
        val across = (1 - PLATED * w / maxOf(w, h)) / 2
        val down = (1 - PLATED * h / maxOf(w, h)) / 2
        return AdaptiveIconDrawable(Color.WHITE.toDrawable(), InsetDrawable(d, across, down, across, down))
    }

    /**
     * [b] in the system icon shape when it comes full-bleed (all four corners opaque): launchers since Android 16 keep
     * their icons that way and put the shape on as they draw them, so a preview has to as well. Icons that already
     * have their shape (ColorOS' cache) are left as they are.
     */
    @WorkerThread
    private fun shaped(ctx: Context, b: Bitmap): Bitmap {
        val w = b.width
        val h = b.height
        if (w < 8 || h < 8) return b
        val inset = maxOf(1, w / 32)
        val corners = listOf(inset to inset, w - 1 - inset to inset, inset to h - 1 - inset, w - 1 - inset to h - 1 - inset)
        if (corners.any { (x, y) -> Color.alpha(b[x, y]) < 250 }) return b
        val shape = plate(ctx, w) ?: return b
        // The shape first, then the icon only where it is (as IconRender.compose puts a glyph on its plate).
        val out = createBitmap(w, h)
        val c = Canvas(out)
        val paint = android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG or android.graphics.Paint.ANTI_ALIAS_FLAG)
        IconRender.drawAt(c, shape, 0, 0, paint)
        paint.xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.SRC_IN)
        IconRender.drawAt(c, b, 0, 0, paint)
        return out
    }

    fun cached(key: String): Bitmap? = cache.get(key)?.bitmap

    /** How long the launcher takes to draw its icons again after a change: published after half a second, then reloaded. */
    private const val SETTLE_MS = 2500L

    /** Set on this thread when the picture being drawn is what the launcher shows ([drawerIcon]), also when it didn't answer. */
    private val launcherAsked = ThreadLocal<Boolean>()

    /** When a page was last opened: what the launcher showed before is asked for again (its icon style, an app's update). */
    @Volatile
    private var opened = 0L

    /** The configuration last seen, and when the launcher shows it. */
    private var seen = -1L
    private var settled = 0L

    /** When the launcher shows the configuration of now, as far as can be told: [SETTLE_MS] after its change was seen. */
    @Synchronized
    private fun settled(now: Long): Long {
        val revision = Store.revision
        if (revision != seen) {
            if (seen >= 0) settled = now + SETTLE_MS
            seen = revision
        }
        return settled
    }

    /**
     * Whether what the launcher showed at [taken] is asked for again [now]: a page was [opened] since, or it is from
     * before the launcher had [settled] after a change.
     */
    internal fun outdated(taken: Long, now: Long, opened: Long, settled: Long): Boolean = taken < opened || settled in taken + 1..now

    /** How long until [key]'s picture is worth another [load], the launcher having been asked right after a change; 0: it stays. */
    fun settlesIn(key: String): Long {
        val taken = cache.get(key)?.taken ?: return 0
        val now = SystemClock.uptimeMillis()
        val settled = settled(now)
        return if (taken < settled) (settled - now).coerceAtLeast(1) else 0
    }

    /**
     * Cached render for [key], computing it with [task] on the calling (background) thread if needed. The launcher's own
     * picture is asked for again when it may have changed there ([outdated]); [cached] shows the one before meanwhile. One
     * drawn here when what [key] stands for no longer held ([current]) isn't kept: an Undo brings the key back.
     */
    @WorkerThread
    fun load(key: String, current: () -> Boolean = { true }, task: () -> Bitmap?): Bitmap? {
        val now = SystemClock.uptimeMillis()
        val settled = settled(now)
        val kept = cache.get(key)
        if (kept != null && (kept.taken == null || !outdated(kept.taken, now, opened, settled))) return kept.bitmap
        launcherAsked.set(false)
        val b = runCatching(task).getOrNull() ?: return kept?.bitmap
        // Its GPU upload starts now, on the render thread, instead of in the frame that first draws it (lists showed
        // "slow bitmap uploads" while scrolling).
        b.prepareToDraw()
        val asked = now.takeIf { launcherAsked.get() == true }
        if (asked != null || runCatching(current).getOrDefault(false)) cache.put(key, Kept(b, asked))
        return b
    }

    fun clear() {
        cache.evictAll()
        synchronized(plates) { plates.clear() }
    }

    @Volatile
    private var lastColors: Pair<Int, Int>? = null

    @Volatile
    private var lastShape: String? = null

    /** Drops renders made with other themed colours (dark mode or the wallpaper changed); called as a page opens. */
    fun sync(ctx: Context) {
        opened = SystemClock.uptimeMillis()
        val now = runCatching { colors(ctx, dark(ctx)) }.getOrNull() ?: return
        val before = lastColors
        lastColors = now
        if (before != null && before != now) cache.evictAll()
    }
}

/**
 * [all] (rules or colour icons, by app) with [value] as one app's own (null: none). They are kept under [target]: the package
 * [pkg], or its entry point [activity], read before the package, when it has several ([entries]: all of them). An update
 * that changes how many there are changes the target: what is left under the other name must not go on deciding. The other
 * entry points keep what they have from the package.
 */
internal fun <V : Any> withOwn(
    all: Map<String, V>, pkg: String, activity: String, target: String, value: V?, entries: List<String> = emptyList(),
): LinkedHashMap<String, V> {
    val out = LinkedHashMap(all)
    if (value == null || target == pkg) out.remove(activity)
    if (value != null) {
        out[target] = value
        return out
    }
    val shared = out.remove(pkg)
    if (shared != null) for (e in entries) if (e != activity) out.putIfAbsent(e, shared)
    return out
}

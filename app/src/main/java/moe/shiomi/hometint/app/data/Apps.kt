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
import android.graphics.drawable.Drawable
import android.os.LocaleList
import android.os.Process
import android.util.LruCache
import androidx.annotation.WorkerThread
import androidx.core.graphics.createBitmap
import androidx.core.graphics.get
import androidx.core.graphics.scale
import java.text.Collator
import moe.shiomi.hometint.app.Edition
import moe.shiomi.hometint.app.LauncherBridge
import moe.shiomi.hometint.app.LauncherShape
import moe.shiomi.hometint.app.NightMode
import moe.shiomi.hometint.app.UiPrefs
import moe.shiomi.hometint.core.AdaptiveDraw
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
        if (changed != null) sequence = changed.sequenceNumber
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

    fun ruleFor(c: Config, entry: AppEntry): Pair<String, AppRule?> {
        val key = targetOf(entry)
        return key to (c.rules[entry.activityTarget] ?: c.rules[entry.pkg])
    }
}

/** Home-screen previews rendered exactly like the hook does (framework shape, same resolver). */
object Previews {
    private val cache = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
    }
    private val plates = HashMap<String, Bitmap>()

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
    fun sized(glyph: Drawable, scale: Float): Drawable = if (scale == 1f) glyph else android.graphics.drawable.InsetDrawable(glyph, (1f - scale) / 2f)

    /** A glyph drawn on the themed plate. */
    @WorkerThread
    fun themed(ctx: Context, glyph: Drawable?, size: Int, dark: Boolean = shownDark(ctx)): Bitmap? {
        if (glyph == null) return null
        LauncherShape.plate(ctx) // loads the reported glyph scale before the first render
        val mask = IconRender.toAlpha8(IconRender.render(ctx, glyph, size)) ?: return null
        val plate = plate(ctx, size) ?: return null
        val (bg, fg) = colors(ctx, dark)
        return IconRender.compose(plate, mask, bg, fg)
    }

    @WorkerThread
    fun forApp(ctx: Context, entry: AppEntry, rules: Rules, size: Int, dark: Boolean = shownDark(ctx), launcher: Boolean = true): Result {
        val r = Resolver.resolve(ctx, entry.component, entry.info, rules, Store.localFiles)
        // (On this launcher ([launcher]): its icon pack's monochrome layer, where the module puts it before a generated
        // glyph. Not for what is made of the glyph: libraries, other systems' themes.)
        if (launcher) LauncherPackGlyph.glyph(ctx, entry, rules, r.source, r.scale)?.let { return Result(themed(ctx, it, size, dark), r.source, pack = true) }
        // (The day's date, as HyperOsIcons has the launcher write it.)
        if (launcher) HyperOsIcons.monetCalendar(ctx, entry, r.source, size, dark, r.scale)?.let {
            return Result(BitmapFactory.decodeByteArray(it.still, 0, it.still.size), r.source)
        }
        return Result(themed(ctx, r.glyph, size, dark), r.source)
    }

    /**
     * The colour icon the launcher shows for [entry] (drawer, search, recents; the home screen where it has no Monet
     * icon): the one [colors] gives it (Store.colorMap: "file:shape[:dark]", "-" for the system's own), in dark mode
     * with [dark] (its picture for dark mode, when it has one), drawn as the launcher draws it (IconRender.renderColor:
     * cut to the system shape, or kept as made in the square an icon covers); else its own icon.
     */
    @WorkerThread
    fun colorIcon(ctx: Context, entry: AppEntry, colors: Map<String, String>, size: Int, dark: Boolean = shownDark(ctx)): Bitmap? {
        val spec = (colors[entry.activityTarget] ?: colors[entry.pkg])?.takeIf { it != "-" }?.split(':') ?: return drawerIcon(ctx, entry, size)
        // (A picture for dark mode that can't be read: the icon, as the launcher draws it then.)
        val image = (spec.getOrNull(2)?.takeIf { dark }?.let(Store::color) ?: Store.color(spec[0])) ?: return drawerIcon(ctx, entry, size)
        val plate = plate(ctx, size)
        val shaped = spec.getOrNull(1) == "system"
        // (Pixel / AOSP Launcher3 with Config.fillShape: a picture on a plate of its own as a cut one, any other on the
        // launcher's white plate, scaled by its outline; as Launcher3Hooks.decorate draws them.)
        if (!shaped && plate != null && plate.width == size && Store.config.fillShape && fillHere) {
            return if (IconRender.isPlate(image)) IconRender.cutToShape(image, plate) else IconRender.fitOnPlate(image, plate)
        }
        return IconRender.renderColor(ctx, image, size, shaped, plate?.let { IconRender.opaqueSquare(it) }, plate)
    }

    /** Whether the module draws colour icons on this phone's launcher the way the Fill setting changes (Pixel, AOSP). */
    private val fillHere by lazy { Edition.MODULE && moe.shiomi.hometint.app.Launchers.current() in Keys.NO_ICON_PACKS }

    /**
     * The drawer icon as the launcher shows it (ART+, redraws), taken from its icon cache through the module. Without
     * the module the app's original icon, read from its resources (Resolver.rawIcon): what the framework hands this
     * process can be a themed or icon-pack copy (One UI icon themes, Huawei/Honor themes, vivo icon packs).
     */
    @WorkerThread
    fun drawerIcon(ctx: Context, entry: AppEntry, size: Int): Bitmap? {
        if (Edition.MODULE) LauncherBridge.drawerIcon(ctx, entry.activityTarget)?.let {
            return shaped(ctx, if (it.width == size && it.height == size) it else it.scale(size, size))
        }
        val d = Resolver.rawIcon(ctx.packageManager, entry.info)
            ?: runCatching { entry.lai.getIcon(ctx.resources.displayMetrics.densityDpi) }.getOrNull() ?: return null
        return shaped(ctx, createBitmap(size, size).also { b -> AdaptiveDraw.draw(d, Canvas(b), size, null) })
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
        if (corners.any { (x, y) -> android.graphics.Color.alpha(b[x, y]) < 250 }) return b
        val shape = plate(ctx, w) ?: return b
        // The shape first, then the icon only where it is (as IconRender.compose puts a glyph on its plate).
        val out = createBitmap(w, h)
        val c = Canvas(out)
        val paint = android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG or android.graphics.Paint.ANTI_ALIAS_FLAG)
        c.drawBitmap(shape, 0f, 0f, paint)
        paint.xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.SRC_IN)
        c.drawBitmap(b, 0f, 0f, paint)
        return out
    }

    fun cached(key: String): Bitmap? = cache.get(key)

    /** Cached render for [key], computing it with [task] on the calling (background) thread if needed. */
    @WorkerThread
    fun load(key: String, task: () -> Bitmap?): Bitmap? {
        cache.get(key)?.let { return it }
        val b = runCatching(task).getOrNull() ?: return null
        // Its GPU upload starts now, on the render thread, instead of in the frame that first draws it (lists showed
        // "slow bitmap uploads" while scrolling).
        b.prepareToDraw()
        cache.put(key, b)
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
        val now = runCatching { colors(ctx, dark(ctx)) }.getOrNull() ?: return
        val before = lastColors
        lastColors = now
        if (before != null && before != now) cache.evictAll()
    }
}

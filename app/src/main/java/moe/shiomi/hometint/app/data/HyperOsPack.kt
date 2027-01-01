// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.LayerDrawable
import android.os.Bundle
import androidx.annotation.WorkerThread
import androidx.core.graphics.createBitmap
import androidx.core.graphics.drawable.toDrawable
import moe.shiomi.hometint.core.PackKeywords
import moe.shiomi.hometint.core.Resolver

/**
 * The icon pack chosen in HomeTint (Config.launcherPack) on HyperOS, whose launcher reads none: every app as a launcher
 * that knows the whole format draws it (as hook/PackLayer.full does inside other launchers), for the theme HomeTint
 * writes (HyperOsIcons). A clock and a calendar are the theme's live icons, so the launcher turns the hands and changes
 * the day by itself.
 */
internal class HyperOsPack private constructor(
    private val ctx: Context,
    private val pkg: String,
    private val installed: Long,
    contents: IconPacks.Contents,
) {
    /** An app's icon: its picture, [HyperOsIcons.SIZE] a side, and the live icon that goes with it. */
    class Icon(val picture: Bitmap, val live: HyperOsLive.Live?)

    private val index = IconPacks.Index(contents.items)
    private val calendars = IconPacks.Index(contents.calendars)
    private val clocks = contents.clocks.associateBy { it.drawable }

    /** How apps without an icon in the pack are drawn (a scale alone, too, as launchers do). */
    private val fallback = contents.fallback ?: contents.scale.takeIf { it != 1f }?.let { IconPacks.Fallback(emptyList(), null, null, it) }

    /** Launchers' keywords (":BROWSER") with their icon's drawable. */
    private val keywords = contents.items.flatMap { i -> i.components.map { it.trim() }.filter { it.startsWith(":") }.map { it to i.drawable } }
        .distinctBy { it.first }

    /** Whether icons change with the day. */
    val anyCalendar = contents.calendars.isNotEmpty()

    /** The apps the keywords stand for now: package -> drawable. */
    private val roles: Map<String, String> by lazy {
        val out = HashMap<String, String>()
        for ((k, d) in keywords) PackKeywords.defaultApp(ctx.packageManager, k).takeIf { it.isNotEmpty() }?.let { out.putIfAbsent(it, d) }
        out
    }

    /** What its icons depend on beside the pack's name: its version, and the default app of each keyword. */
    fun state(): String = "$installed ${roles.toSortedMap()}"

    /** [e]'s icon in light mode, or with [dark] in dark mode (null there: the same as in light mode); null when the pack has nothing for it. */
    @WorkerThread
    fun icon(e: AppEntry, dark: Boolean): Icon? {
        val cls = e.component.className
        val item = index.item(e.pkg, cls)?.drawable
        val clock = item?.let { clocks[it] }
        if (clock != null) (if (dark) differing({ clockIcon(clock, false) }, { clockIcon(clock, true) }) else clockIcon(clock, false))?.let { return it }
        // (Dark mode with the same clock: nothing of its own, below neither.)
        if (clock != null && dark && clockIcon(clock, false) != null) return null
        val prefix = calendars.item(e.pkg, cls)?.drawable
        if (prefix != null && IconPacks.picture(ctx, pkg, prefix + Resolver.day()) != null) return calendarIcon(prefix, item, dark)
        val name = item ?: if (index.item(e.pkg, null) == null) roles[e.pkg] else null
        if (name != null) {
            val b = if (dark) IconPacks.nightPicture(ctx, pkg, name) else IconPacks.picture(ctx, pkg, name)
            if (b != null) return Icon(fit(b, HyperOsIcons.SIZE), null)
            if (dark && IconPacks.picture(ctx, pkg, name) != null) return null
        }
        // (A back plate is the same in both modes.)
        return if (dark) null else plated(e)
    }

    /** The dark icon when it shows something else than the light one. */
    private fun differing(light: () -> Icon?, dark: () -> Icon?): Icon? {
        val d = dark() ?: return null
        return d.takeIf { light()?.picture?.sameAs(it.picture) != true }
    }

    // ---- calendars ---------------------------------------------------------------------------------------------------

    /** Today's picture of calendar [prefix], and its days as a live icon (a day the pack leaves out shows [item], as launchers do). */
    private fun calendarIcon(prefix: String, item: String?, dark: Boolean): Icon? {
        val names = (1..31).map { prefix + it }
        val nights = if (dark) names.map { IconPacks.nightPicture(ctx, pkg, it) } else emptyList()
        if (dark && nights.all { it == null }) return null
        val other by lazy(LazyThreadSafetyMode.NONE) { item?.let { IconPacks.picture(ctx, pkg, it) } }
        val today = Resolver.day() - 1
        var picture: Bitmap? = null
        val days = ArrayList<ByteArray>(31)
        for ((i, n) in names.withIndex()) {
            val b = nights.getOrNull(i) ?: IconPacks.picture(ctx, pkg, n) ?: other ?: continue
            if (i == today) picture = fit(b, HyperOsIcons.SIZE)
            days += Store.png(fit(b, HyperOsLive.SIZE))
        }
        // (With a day missing the picture is made anew each day, HyperOsIcons.inputs.)
        val live = if (days.size == 31) HyperOsLive.Live.Calendar(days, days[today]) else null
        return Icon(picture ?: return null, live)
    }

    // ---- clocks ------------------------------------------------------------------------------------------------------

    private fun clockIcon(tag: IconPacks.ClockTag, dark: Boolean): Icon? =
        IconPacks.denseDrawable(ctx, pkg, tag.drawable, dark)?.let { parts(it, tag) }?.let { live(it) }

    /** A clock in pieces, [HyperOsLive.SIZE] a side: what is under its hands, its hands (hour, minute) and what is above them. */
    private class Parts(val face: Bitmap, val hands: List<HyperOsIcons.HandPicture>, val top: Bitmap?)

    /**
     * Clock drawable [d] in pieces: an adaptive icon's background and foreground layers, or a layer list's, each as it stands at the
     * time [tag] says it shows. The second hand is left out, as launchers do. Null when it has no hour or minute hand of its own.
     */
    private fun parts(d: Drawable, tag: IconPacks.ClockTag): Parts? {
        val adaptive = d as? AdaptiveIconDrawable
        val list = (adaptive?.foreground ?: d) as? LayerDrawable ?: return null
        if (list.numberOfLayers > moe.shiomi.hometint.format.LibraryZip.MAX_CLOCK_LAYERS) return null
        // (Each layer in its whole bounds, LibraryMaker.stacked.)
        list.paddingMode = LayerDrawable.PADDING_MODE_STACK
        val size = HyperOsLive.SIZE
        val outline = adaptive?.let {
            it.setBounds(0, 0, size, size)
            it.iconMask
        }
        // (An adaptive icon's layers are half as large again as what is seen of them.)
        val edge = if (adaptive == null) 0 else Math.round(size / 4f)
        fun draw(l: Drawable?, on: Bitmap) {
            l ?: return
            l.setBounds(-edge, -edge, size + edge, size + edge)
            l.draw(Canvas(on))
        }
        val face = createBitmap(size, size)
        var top: Bitmap? = null
        val hands = ArrayList<HyperOsIcons.HandPicture>()
        draw(adaptive?.background, face)
        for (i in 0 until list.numberOfLayers) {
            val l = list.getDrawable(i) ?: continue
            when (i) {
                tag.secondIndex -> Unit
                tag.hourIndex, tag.minuteIndex -> {
                    val minute = i == tag.minuteIndex
                    // (The level launchers give the hand at that time: ClockDrawableWrapper.)
                    l.level = if (minute) tag.hour * 60 else tag.minute
                    hands += HyperOsIcons.HandPicture(
                        createBitmap(size, size).also { draw(l, it) }, minute, if (minute) tag.minute * 6f else tag.hour * 30f + tag.minute / 2f,
                    )
                }
                else -> draw(l, if (hands.isEmpty()) face else top ?: createBitmap(size, size).also { top = it })
            }
        }
        if (hands.isEmpty()) return null
        return Parts(outline?.let { cut(face, it) } ?: face, hands, top?.let { t -> outline?.let { cut(t, it) } ?: t })
    }

    private fun live(p: Parts): Icon {
        val clock = HyperOsIcons.clock(p.face, p.hands, HyperOsLive.SIZE / 2f, HyperOsLive.SIZE / 2f, p.top)
        return Icon(fit(clock.whole, HyperOsIcons.SIZE), clock.live)
    }

    // ---- apps without an icon in the pack ---------------------------------------------------------------------------

    /** [e]'s own icon as the pack draws apps it has no icon for (back plate, mask, picture on top, scale); an app's own live clock keeps turning. */
    private fun plated(e: AppEntry): Icon? {
        val f = fallback ?: return null
        val clock = ownClock(e)?.let { p ->
            val face = IconPacks.masked(ctx, pkg, f, p.face.toDrawable(ctx.resources), HyperOsLive.SIZE, e.pkg, live = true)
            val scale = IconPacks.shownScale(ctx, pkg, f)
            face?.let { Parts(it, p.hands.map { h -> HyperOsIcons.HandPicture(scaled(h.picture, scale), h.minute, h.shown) }, p.top?.let { t -> scaled(t, scale) }) }
        }
        if (clock != null) return live(clock)
        return LibraryMaker.masked(ctx, pkg, f, e, HyperOsIcons.SIZE)?.let { Icon(it, null) }
    }

    /** The clock app [e] gives launchers for its icon (Launcher3's meta-data), or null. */
    private fun ownClock(e: AppEntry): Parts? = runCatching {
        val pm = ctx.packageManager
        val meta: Bundle = pm.getApplicationInfo(e.pkg, PackageManager.GET_META_DATA).metaData ?: return null
        val key = "com.android.launcher3."
        val id = meta.getInt(key + "LEVEL_PER_TICK_ICON_ROUND", 0)
        if (id == 0) return null
        fun value(name: String, default: Int) = meta.getInt(key + name, default)
        val tag = IconPacks.ClockTag(
            "", value("HOUR_LAYER_INDEX", -1), value("MINUTE_LAYER_INDEX", -1), value("SECOND_LAYER_INDEX", -1),
            value("DEFAULT_HOUR", 0), value("DEFAULT_MINUTE", 0), value("DEFAULT_SECOND", 0),
        )
        pm.getResourcesForApplication(e.pkg).getDrawable(id, null)?.mutate()?.let { parts(it, tag) }
    }.getOrNull()

    companion object {
        /** A pack's icon map as read last. */
        private class Read(val pkg: String, val installed: Long, val contents: IconPacks.Contents)

        @Volatile private var last: Read? = null

        /** The pack chosen in [c], its map read once per version; null without one, or when it isn't installed or its map can't be read. */
        @WorkerThread
        fun of(ctx: Context, c: Config): HyperOsPack? {
            val pkg = c.launcherPack.ifEmpty { return null }
            val installed = runCatching { ctx.packageManager.getPackageInfo(pkg, 0).lastUpdateTime }.getOrNull() ?: return null
            val read = last?.takeIf { it.pkg == pkg && it.installed == installed }
                ?: runCatching { Read(pkg, installed, IconPacks.contents(ctx, pkg)) }
                    .onFailure { android.util.Log.w("HomeTint", "icon pack $pkg not read", it) }.getOrNull()?.also { last = it }
                ?: return null
            return HyperOsPack(ctx.applicationContext, pkg, installed, read.contents)
        }

        /** [b] on a square [size] a side, as large as fits, in its middle. */
        fun fit(b: Bitmap, size: Int): Bitmap {
            if (b.width == size && b.height == size) return b
            val k = size / maxOf(b.width, b.height).toFloat()
            val w = Math.round(b.width * k).coerceAtLeast(1)
            val h = Math.round(b.height * k).coerceAtLeast(1)
            return place(b, size, Rect((size - w) / 2, (size - h) / 2, (size - w) / 2 + w, (size - h) / 2 + h))
        }

        /** [b] at [scale] about its middle. */
        fun scaled(b: Bitmap, scale: Float): Bitmap {
            val side = Math.round(b.width * scale).coerceAtLeast(1)
            val at = (b.width - side) / 2
            return place(b, b.width, Rect(at, at, at + side, at + side))
        }

        private fun place(b: Bitmap, size: Int, at: Rect): Bitmap = createBitmap(size, size).also {
            Canvas(it).drawBitmap(b, null, at, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
        }

        /** [b] inside [outline]. */
        fun cut(b: Bitmap, outline: Path): Bitmap {
            val out = createBitmap(b.width, b.height)
            val c = Canvas(out)
            c.drawPath(outline, Paint(Paint.ANTI_ALIAS_FLAG))
            c.drawBitmap(b, 0f, 0f, Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN) })
            return out
        }
    }
}

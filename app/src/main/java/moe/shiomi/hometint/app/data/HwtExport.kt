// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import androidx.annotation.WorkerThread
import androidx.core.graphics.createBitmap
import androidx.core.graphics.drawable.toDrawable
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream
import java.util.Locale
import moe.shiomi.hometint.format.HwtTheme

/**
 * A library written as a Huawei / Honor theme ([HwtTheme]): one icon for each app it has an icon for, the colour icon
 * where there is one, else the Monet icon drawn in the wallpaper's colours as HomeTint shows it now. A library imported
 * from a theme is written over that theme: its icons change, everything else in it stays. Otherwise the wallpapers and
 * previews a theme needs are made of the same colours and the first icons; the description takes the library's name
 * (its Chinese name as the Chinese title), author, version and description.
 */
object HwtExport {
    /** Icons shown on the previews, at most. */
    private const val PREVIEW_ICONS = 24

    /** Most bytes read from a theme written over ([HwtTheme.rewrite]): its wallpapers, fonts, videos. */
    private const val REWRITE_BUDGET = 512L shl 20

    /**
     * Writes library [lib] to [out] as a theme: over the theme it was imported from when it was (only the icons
     * change), else a theme of its own. Returns the icons written; [Libraries.NoIconsException] when none is for an app.
     */
    @WorkerThread
    fun write(ctx: Context, lib: LibraryRef, out: OutputStream): Int {
        val chosen = chosen(lib)
        // (Only icons for an app can be named in a theme.)
        if (chosen.keys.none { HwtTheme.iconName(it) != null }) throw Libraries.NoIconsException()
        Store.themeOriginal(lib.id)?.let { base -> return rewrite(ctx, base, chosen, out) }
        val author = lib.author.ifEmpty { "HomeTint" }
        val description = HwtTheme.Description(
            title = lib.name,
            titleCn = lib.title(Locale.SIMPLIFIED_CHINESE),
            author = author,
            designer = author,
            version = HwtTheme.version(lib.version),
            brief = lib.description,
        )
        return writeTheme(ctx, description, chosen.asSequence().map { (target, icons) -> target to { icons.firstNotNullOfOrNull { draw(ctx, it) } } }, out)
    }

    /**
     * A theme of its own written to [out]: [description], and the icons [icons] give (app or activity -> its picture,
     * [HwtTheme.ICON_SIDE] a side, drawn when its turn comes); its wallpapers and previews made of the wallpaper's
     * colours and the first icons. Returns the icons written ([progress] says how many as it goes);
     * [Libraries.NoIconsException] when none is for an app.
     */
    @WorkerThread
    internal fun writeTheme(ctx: Context, description: HwtTheme.Description, icons: Sequence<Pair<String, () -> Bitmap?>>, out: OutputStream,
                            progress: (Int) -> Unit = {}): Int {
        val (from, to) = ctx.getColor(android.R.color.system_accent1_100) to ctx.getColor(android.R.color.system_accent3_200)
        // Each icon drawn and written in turn (a library may have thousands); the first ones kept for the previews.
        val shown = ArrayList<Bitmap>()
        var written = 0
        HwtTheme.write(out, description, { put ->
            for ((target, picture) in icons) {
                val name = HwtTheme.iconName(target) ?: continue
                val b = picture() ?: continue
                // (A name already in the theme, as a package and an activity of that name can give: not counted again.)
                if (!put(name, Store.png(b))) continue
                written++
                if (written % 10 == 0) progress(written)
                if (shown.size < PREVIEW_ICONS) shown += b
            }
        }) { path ->
            val (w, h) = HwtTheme.PICTURES.getValue(path)
            jpeg(picture(w, h, from, to, if (path in WITH_ICONS) shown else emptyList()))
        }
        if (written == 0) throw Libraries.NoIconsException()
        return written
    }

    /**
     * Theme [base] written to [out] with library [lib]'s icons in place of its own and the ones it lacks added; the
     * rest of it as it is (HwtTheme.rewrite). Returns the icons written.
     */
    @WorkerThread
    fun rewrite(ctx: Context, base: File, lib: LibraryRef, out: OutputStream): Int = rewrite(ctx, base, chosen(lib), out)

    /** One icon per app or activity (target -> its icons): the colour icon first, the Monet icon if its file is gone. */
    private fun chosen(lib: LibraryRef): Map<String, List<LibIcon>> {
        val chosen = LinkedHashMap<String, MutableList<LibIcon>>()
        for (icon in Store.libraryIcons(lib.id)) {
            val t = icon.target ?: continue
            chosen.getOrPut(t) { ArrayList(2) } += icon
        }
        for (l in chosen.values) l.sortBy { !it.color }
        return chosen
    }

    private fun rewrite(ctx: Context, base: File, chosen: Map<String, List<LibIcon>>, out: OutputStream): Int {
        // By the name a theme gives an icon (package or class name).
        val byName = LinkedHashMap<String, List<LibIcon>>()
        for ((t, icons) in chosen) HwtTheme.iconName(t)?.let { byName.putIfAbsent(it.removeSuffix(".png"), icons) }
        if (byName.isEmpty()) throw Libraries.NoIconsException()
        val done = HashSet<String>()
        fun picture(name: String): ByteArray? {
            val icons = byName[name] ?: return null
            done += name
            val b = icons.firstNotNullOfOrNull { draw(ctx, it) } ?: return null
            return Store.png(b).also { b.recycle() }
        }
        val r = moe.shiomi.hometint.format.LibraryZip.open(base).use { z ->
            HwtTheme.rewrite(z, out, REWRITE_BUDGET, ::picture) { put ->
                for (name in byName.keys) if (name !in done) picture(name)?.let { put("$name.png", it) }
            }
        }
        val n = r.replaced + r.added
        if (n == 0) throw Libraries.NoIconsException()
        return n
    }

    /** The previews that show icons; the others (lock screen, widgets) show the wallpaper. */
    private val WITH_ICONS = setOf("preview/cover.jpg", "preview/icon_small.jpg", "preview/icon_small_1.jpg", "preview/preview_icons_0.jpg")

    /** File name for library [lib]'s theme (plain ASCII; today's date when its name has none). */
    fun fileName(lib: LibraryRef): String =
        HwtTheme.fileName(lib.name, java.text.SimpleDateFormat("yyyyMMdd", Locale.ROOT).format(java.util.Date()))

    /** [icon] as a theme's icon: a colour icon scaled to [HwtTheme.ICON_SIDE], a Monet icon on the themed plate. */
    private fun draw(ctx: Context, icon: LibIcon): Bitmap? {
        val side = HwtTheme.ICON_SIDE
        if (icon.color) {
            val f = File(Store.colorsDir, "${icon.file}.png").takeIf { it.isFile } ?: return null
            val b = runCatching { BitmapFactory.decodeFile(f.path) }.getOrNull() ?: return null
            val out = createBitmap(side, side)
            Canvas(out).drawBitmap(b, null, RectF(0f, 0f, side.toFloat(), side.toFloat()), Paint(Paint.FILTER_BITMAP_FLAG))
            return out
        }
        val mask = Store.mask(icon.file) ?: return null
        // (In the light theme's colours, as the theme's stamp counts them: HwtThemes.stamp.)
        return Previews.themed(ctx, mask.toDrawable(ctx.resources), side, dark = false)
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

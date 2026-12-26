// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.drawable.AdaptiveIconDrawable
import androidx.core.graphics.createBitmap
import androidx.core.graphics.drawable.toDrawable
import androidx.core.graphics.withRotation
import kotlin.math.roundToInt
import moe.shiomi.hometint.core.IconRender
import moe.shiomi.hometint.format.HwtTheme

/**
 * The pictures converting a Huawei / Honor theme into a library needs drawn (HwtTheme.toLibrary), and the same
 * conversions the other way for writing one (HwtExport): a layered icon made flat, a clock's hand on a square, MagicOS's
 * plates under a calendar or a clock cut to the mask, and the theme's look for apps without an icon as a library's fallback;
 * and pictures on the phone's icon plate with the room around it the makers' own icons have.
 */
internal object HwtPictures : HwtTheme.Pictures {
    /** Largest side a picture made here gets. */
    private const val MAX_SIDE = 512

    /** Pictures read here are decoded no larger than about this on a side. */
    private const val MAX_READ = 768

    /** Least and most scale of an app's icon in a fallback, as a library zip takes it (LibraryZip). */
    private const val MIN_SCALE = 0.01f
    private const val MAX_SCALE = 2f

    private fun read(b: ByteArray?): Bitmap? = b?.let { runCatching { Libraries.decodeSampled(it, MAX_READ) }.getOrNull() }

    /**
     * A bitmap to draw [like] into, in its colour space when that is wider than sRGB (a theme's pictures are Display
     * P3: drawn into sRGB, their colours outside it would be cut, and written they would no longer be the same picture).
     */
    fun canvasLike(width: Int, height: Int, vararg like: Bitmap?): Bitmap {
        val space = like.firstNotNullOfOrNull { b -> b?.colorSpace?.takeIf { it.isWideGamut } }
        return if (space == null) createBitmap(width, height) else createBitmap(width, height, Bitmap.Config.ARGB_8888, true, space)
    }

    /** Layers drawn as Android draws an adaptive icon (the middle two thirds, in this phone's icon shape), at their own size. */
    override fun flat(foreground: ByteArray?, background: ByteArray?): ByteArray? {
        val fg = read(foreground)
        val bg = read(background)
        if (fg == null && bg == null) return null
        val layer = maxOf(fg?.width ?: 0, fg?.height ?: 0, bg?.width ?: 0, bg?.height ?: 0)
        val side = (layer * 2 / 3).coerceIn(1, MAX_SIDE)
        val res = Resources.getSystem()
        val d = AdaptiveIconDrawable(bg?.toDrawable(res) ?: Color.TRANSPARENT.toDrawable(), fg?.toDrawable(res) ?: Color.TRANSPARENT.toDrawable())
        val out = createBitmap(side, side)
        d.setBounds(0, 0, side, side)
        d.draw(Canvas(out))
        return Store.png(out)
    }

    override fun square(hand: ByteArray): ByteArray? {
        val h = read(hand) ?: return null
        val side = maxOf(h.width, h.height)
        if (h.width == h.height) return Store.png(h)
        val out = canvasLike(side, side, h)
        Canvas(out).drawBitmap(h, (side - h.width) / 2f, (side - h.height) / 2f, null)
        return Store.png(out)
    }

    /**
     * Huawei's launcher keeps of an app's icon what [mask] covers (alpha), the icon scaled so its picture is as wide as
     * the mask's covering part and a pixel (S − 8 of the S-wide plate without a mask); a library's mask cuts away what it
     * covers, the icon scaled by a factor of the plate. So the mask is turned over and the factor taken from its width.
     */
    override fun fallback(backs: List<ByteArray>, mask: ByteArray?, border: ByteArray?): HwtTheme.Fallback? {
        val plates = backs.mapNotNull { b -> read(b)?.let { Store.png(it) } }
        val m = read(mask)
        val upon = read(border)?.takeIf { !transparent(it) }?.let { Store.png(it) }
        val side = (m ?: read(border) ?: backs.firstNotNullOfOrNull(::read))?.width ?: return null
        val scale: Float
        val cut: ByteArray?
        if (m != null) {
            val box = coveredWidth(m)
            scale = if (box > 0) (box + 1f) / side else 1f
            cut = Store.png(inverted(m))
        } else {
            scale = (side - 8f) / side
            cut = null
        }
        if (plates.isEmpty() && cut == null && upon == null && scale == 1f) return null
        return HwtTheme.Fallback(plates, cut, upon, scale.coerceIn(MIN_SCALE, MAX_SCALE))
    }

    /** The colour space of picture [b] when it is wider than sRGB ([canvasLike]); null otherwise. */
    private fun wideSpace(b: ByteArray): android.graphics.ColorSpace? {
        val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeByteArray(b, 0, b.size, o)
        return o.outColorSpace?.takeIf { it.isWideGamut }
    }

    /** At most [MAX_SIDE] a side: the canvas and the picture on it scaled alike (a clock's layers fill the icon each). */
    override fun drawn(width: Int, height: Int, layers: List<HwtTheme.Layer>): ByteArray? {
        // (One picture at a time: a live icon's many, all held at once, could take all the memory.)
        val space = layers.firstNotNullOfOrNull { l -> wideSpace(l.picture) }
        val k = minOf(1f, MAX_SIDE / maxOf(width, height).toFloat())
        val w = maxOf(1, Math.round(width * k))
        val h = maxOf(1, Math.round(height * k))
        val out = if (space == null) createBitmap(w, h) else createBitmap(w, h, Bitmap.Config.ARGB_8888, true, space)
        val c = Canvas(out)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        for (l in layers) {
            val size = moe.shiomi.hometint.format.ImageHeader.size(l.picture) ?: return null
            val p = read(l.picture) ?: return null
            val left = (l.left * k).toFloat()
            val top = (l.top * k).toFloat()
            c.withRotation(l.degrees.toFloat(), width * k / 2f, height * k / 2f) {
                drawBitmap(p, null, RectF(left, top, left + size.first * k, top + size.second * k), paint)
            }
            p.recycle()
        }
        return Store.png(out)
    }

    override fun plate(plate: ByteArray, mask: ByteArray?, upon: ByteArray?): ByteArray? {
        val p = read(plate) ?: return null
        val side = maxOf(p.width, p.height).coerceIn(1, MAX_SIDE)
        val out = createBitmap(side, side)
        val c = Canvas(out)
        val box = RectF(0f, 0f, side.toFloat(), side.toFloat())
        val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        c.drawBitmap(p, null, box, paint)
        read(mask)?.let { m -> c.drawBitmap(m, null, box, Paint(Paint.FILTER_BITMAP_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) }) }
        read(upon)?.let { c.drawBitmap(it, null, box, paint) }
        return Store.png(out)
    }

    /** Whether nothing of [b] shows. */
    private fun transparent(b: Bitmap): Boolean {
        val row = IntArray(b.width)
        for (y in 0 until b.height) {
            b.getPixels(row, 0, b.width, 0, y, b.width, 1)
            if (row.any { Color.alpha(it) != 0 }) return false
        }
        return true
    }

    /** Width of the part of [b] anything shows in (0 when nothing does). */
    private fun coveredWidth(b: Bitmap): Int {
        var left = b.width
        var right = -1
        val row = IntArray(b.width)
        for (y in 0 until b.height) {
            b.getPixels(row, 0, b.width, 0, y, b.width, 1)
            for (x in row.indices) if (Color.alpha(row[x]) != 0) {
                if (x < left) left = x
                if (x > right) right = x
            }
        }
        return if (right < left) 0 else right - left + 1
    }

    /** [b]'s alpha turned over (black where it was clear, and the other way). */
    private fun inverted(b: Bitmap): Bitmap {
        val out = createBitmap(b.width, b.height)
        val row = IntArray(b.width)
        for (y in 0 until b.height) {
            b.getPixels(row, 0, b.width, 0, y, b.width, 1)
            for (x in row.indices) row[x] = Color.argb(255 - Color.alpha(row[x]), 0, 0, 0)
            out.setPixels(row, 0, b.width, 0, y, b.width, 1)
        }
        return out
    }

    // ---- the other way: a library's pictures as a theme has them (HwtExport) ------------------------------------------

    /**
     * A theme's look for apps without an icon (PNGs): icon_background_NN, icon_mask, icon_border; [layers]: icons with
     * layers show as they are in a theme with it ([layersShow]).
     */
    class ThemeFallback(val backs: List<ByteArray>, val mask: ByteArray, val border: ByteArray, val layers: Boolean)

    /**
     * A library's fallback as a theme's ([side] its plates' side): its plates at that side, its mask turned over (what it
     * cut away kept) within the middle square its icon [scale] covers, less a pixel, as Huawei's launcher fits the icon to
     * it; with no mask, the phone's icon shape in that square ([plate]: it at a side), which launchers with icon packs cut
     * an adaptive icon to and Huawei's doesn't. And the picture on top (a clear one without: the plates show only with it).
     */
    fun themeFallback(backs: List<Bitmap>, mask: Bitmap?, upon: Bitmap?, scale: Float, side: Int, plate: (Int) -> Bitmap?): ThemeFallback {
        val box = (scale * side).roundToInt().minus(1).coerceIn(1, side)
        val start = (side - box) / 2
        val shape = if (mask == null) plate(box) else null
        val m = if (shape != null) boxed(shape, shape, side, box) else createBitmap(side, side)
        val c = Canvas(m)
        if (mask != null) {
            c.drawBitmap(inverted(mask), null, RectF(0f, 0f, side.toFloat(), side.toFloat()), Paint(Paint.FILTER_BITMAP_FLAG))
            // (Nothing outside the square: the icon is fitted to what the mask covers.)
            val clear = Paint().apply { xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.CLEAR) }
            c.drawRect(0f, 0f, side.toFloat(), start.toFloat(), clear)
            c.drawRect(0f, (start + box).toFloat(), side.toFloat(), side.toFloat(), clear)
            c.drawRect(0f, 0f, start.toFloat(), side.toFloat(), clear)
            c.drawRect((start + box).toFloat(), 0f, side.toFloat(), side.toFloat(), clear)
        } else if (shape == null) {
            c.drawRect(start.toFloat(), start.toFloat(), (start + box).toFloat(), (start + box).toFloat(), Paint().apply { color = Color.BLACK })
        }
        return ThemeFallback(backs.map { Store.png(sized(it, side)) }, Store.png(m), Store.png(upon?.let { sized(it, side) } ?: createBitmap(side, side)),
            layersShow(backs.isNotEmpty(), m, upon))
    }

    /** Whether icons with layers show as they are in a theme with [look] (HwtTheme.layersShow). */
    fun layersShow(look: HwtTheme.Look): Boolean = layersShow(look.plates, read(look.mask), read(look.border))

    private fun layersShow(plates: Boolean, mask: Bitmap?, border: Bitmap?): Boolean =
        HwtTheme.layersShow(plates, mask?.let(::coveredWidth) ?: 0, mask?.width ?: 0, border != null && !transparent(border))

    /**
     * [b], a picture on the phone's icon plate ([plate], as large), on a clear canvas [side] a side with the plate filling
     * the middle [box] of it (HwtTheme.plateSide), whatever room the plate has around it itself; an alpha mask in [color].
     */
    fun boxed(b: Bitmap, plate: Bitmap, side: Int, box: Int = HwtTheme.plateSide(side), color: Int = Color.BLACK): Bitmap {
        val out = createBitmap(side, side)
        val start = ((side - box) / 2).toFloat()
        Canvas(out).drawBitmap(b, IconRender.opaqueSquare(plate), RectF(start, start, start + box, start + box),
            Paint(Paint.FILTER_BITMAP_FLAG).apply { this.color = color })
        return out
    }

    /** [b] at [side] × [side] (itself when it is). */
    fun sized(b: Bitmap, side: Int): Bitmap {
        if (b.width == side && b.height == side) return b
        val out = canvasLike(side, side, b)
        Canvas(out).drawBitmap(b, null, RectF(0f, 0f, side.toFloat(), side.toFloat()), Paint(Paint.FILTER_BITMAP_FLAG))
        return out
    }

    /**
     * A clock's hand ([b], on the clock's square, showing the time the clock's pictures show) as a theme has it: turned
     * back by [degrees] to point at 12, cut to the narrowest strip about the middle that holds it, as tall as the clock.
     */
    fun hand(b: Bitmap, degrees: Float): Bitmap {
        val side = maxOf(b.width, b.height)
        val turned = canvasLike(side, side, b)
        Canvas(turned).apply {
            rotate(-degrees, side / 2f, side / 2f)
            drawBitmap(b, (side - b.width) / 2f, (side - b.height) / 2f, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
        }
        var reach = 0
        val row = IntArray(side)
        for (y in 0 until side) {
            turned.getPixels(row, 0, side, 0, y, side, 1)
            for (x in row.indices) if (Color.alpha(row[x]) != 0) reach = maxOf(reach, kotlin.math.abs(2 * x + 1 - side))
        }
        // (Even, so the strip's middle is the clock's.)
        val w = ((reach + 2) / 2 * 2).coerceIn(2, side)
        val left = (side - w) / 2
        return Bitmap.createBitmap(turned, left, 0, w, side)
    }
}

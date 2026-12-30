// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import androidx.core.graphics.createBitmap
import moe.shiomi.hometint.core.IconRender
import moe.shiomi.hometint.core.Keys

/**
 * What a colour icon pack does to every icon in it: cut to a [shape] of the pack's own (null: each as its library says)
 * and drawn at another [size]. Its icons are pictures then, which launchers show as they are, so both hold in every
 * launcher; an adaptive icon would get the launcher's shape and size instead. (Moving clocks have to stay adaptive icons:
 * the launcher shapes those.)
 */
internal class PackLook private constructor(val shape: PackShape?, val size: Float) {
    /** The same for the same look, in every process (a pack's stamp holds it). */
    val id: String = (shape?.id ?: "-") + ":" + size

    /**
     * Icon [src] as the pack has it, [side] px square. [cut]: its library has it cut to the system's icon shape, [plate] at
     * that side, for a pack without a shape of its own.
     */
    fun draw(src: Bitmap, side: Int, cut: Boolean, plate: () -> Bitmap?): Bitmap {
        val shaped = when {
            // (An icon with a plate of its own gets the shape in its place, any other goes on a white one: cut, it would
            // lose what sticks out.)
            shape != null -> shape.cutPlate(side)?.let { if (IconRender.isPlate(src)) IconRender.cutToShape(src, it) else IconRender.fitOnPlate(src, it) }
            cut -> plate()?.let { IconRender.cutToShape(src, it) }
            else -> null
        } ?: src
        val scale = drawnSize(shaped)
        if (scale == 1f && shaped.width == side && shaped.height == side) return shaped
        // (The longer side fills the square, as launchers fit a picture.)
        val fit = side.toFloat() / maxOf(shaped.width, shaped.height) * scale
        val w = shaped.width * fit / 2
        val h = shaped.height * fit / 2
        val middle = side / 2f
        return createBitmap(side, side).also {
            Canvas(it).drawBitmap(shaped, null, RectF(middle - w, middle - h, middle + w, middle + h), Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
        }
    }

    /** [size] for icon [b]: made larger only until what is painted reaches the picture's edge, so nothing is cut off. */
    private fun drawnSize(b: Bitmap): Float {
        if (size <= 1f) return size
        val r = IconRender.alphaBounds(b, PAINTED)
        if (r.isEmpty) return 1f
        return minOf(size, room(r.left, r.right, b.width), room(r.top, r.bottom, b.height)).coerceAtLeast(1f)
    }

    companion object {
        /** Begins the names pictures drawn with a look are cached under: another one when [draw] changes. */
        const val VERSION = "look1-"

        /** Alpha from which a pixel counts as painted (a soft shadow's rim doesn't). */
        private const val PAINTED = 16

        /** How much larger what lies between [from] and [to] of [of] pixels can be drawn about the middle within them. */
        internal fun room(from: Int, to: Int, of: Int): Float {
            val middle = of / 2f
            return middle / maxOf(middle - from, to - middle, 1f)
        }

        /** The look pack [r] gives its icons; null: every icon as it is (a Monet pack's are sized as glyphs, IconPackExport.configFor). */
        fun of(r: IconPackExport.Record): PackLook? =
            if (r.style != IconPackExport.Style.COLOR) null else of(r.shape.takeIf { r.cut && it != PackShape.OPEN }, r.size)

        fun of(shape: PackShape?, size: Float): PackLook? = if (shape == null && size == 1f) null else PackLook(shape, size)

        /** The largest size a pack can have: icons cut to a shape fill the picture already. */
        fun largest(cut: Boolean): Float = if (cut) 1f else Keys.MAX_SCALE
    }
}

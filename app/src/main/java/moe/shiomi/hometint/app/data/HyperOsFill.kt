// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import androidx.core.graphics.createBitmap
import moe.shiomi.hometint.core.IconRender

/**
 * How the colour pictures of one live icon (a calendar's days or background, a clock's layers) fill the icon's shape
 * [plate] with Config.fillShape, as Previews.colorIcon draws an icon that stays as it is: [onPlate], on a plate of their
 * own, they are cut to the shape; any others go on a white plate, scaled by their outline ([far]: their farthest painted
 * point from the centre, as a share of their width).
 *
 * Both are found once for a live icon, from all its pictures of light mode, and hold in dark mode too. Picture by picture
 * the "1" came out larger than the "28", and the icon would change its size with the day or the mode.
 */
internal class HyperOsFill(private val plate: Bitmap, private val onPlate: Boolean, private val far: Float) {
    /** [picture] in the icon's shape, as large as it. */
    fun draw(picture: Bitmap): Bitmap =
        if (onPlate) IconRender.cutToShape(picture, plate) else IconRender.fitOnPlate(picture, plate, far * picture.width)

    /** For a clock whose layers that don't turn are [statics]: the part of a layer that shows, and where [draw] puts it. The hands go the same way. */
    fun place(statics: Bitmap): Pair<Rect, RectF> {
        val area = IconRender.alphaBounds(plate, 128)
        return if (onPlate) IconRender.opaqueSquare(statics) to RectF(area)
        else Rect(0, 0, statics.width, statics.height) to IconRender.placeOnPlate(statics.width, statics.height, area, far * statics.width)
    }

    /** [layer], one drawn over a clock's hands and as large as the icon, inside the shape. */
    fun inShape(layer: Bitmap): Bitmap = createBitmap(plate.width, plate.height).also { out ->
        val c = Canvas(out)
        c.drawBitmap(plate, 0f, 0f, null)
        c.drawBitmap(layer, 0f, 0f, Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN) })
    }

    /** The size of what the launcher writes on [background], 1 on one that is as large as the icon. */
    fun textScale(background: Bitmap): Float = if (onPlate) 1f else place(background).second.width() / IconRender.opaqueSquare(plate).width()

    companion object {
        /** For a calendar with these [pictures] in light mode. */
        fun of(plate: Bitmap, pictures: Sequence<Bitmap>): HyperOsFill {
            var onPlate = true
            var far = 0f
            for (b in pictures) {
                onPlate = onPlate && IconRender.isPlate(b)
                far = maxOf(far, IconRender.farRadius(b) / b.width)
            }
            return HyperOsFill(plate, onPlate, far)
        }

        /** For a clock: its [statics] in light mode, and all it shows then ([layers]), the hands turned about the middle. */
        fun of(plate: Bitmap, statics: Bitmap, layers: List<Bitmap>): HyperOsFill =
            HyperOsFill(plate, IconRender.isPlate(statics), layers.maxOfOrNull { IconRender.farRadius(it) / it.width } ?: 0f)
    }
}

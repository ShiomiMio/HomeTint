// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import android.graphics.Bitmap
import moe.shiomi.hometint.core.ColorLook

/**
 * What a colour icon pack does to every icon in it: cut to a [shape] of the pack's own (null: each as its library says)
 * and drawn at another [size] (ColorLook). Its icons are pictures then, which launchers show as they are, so both hold in
 * every launcher; an adaptive icon would get the launcher's shape and size instead. (Moving clocks have to stay adaptive
 * icons: the launcher shapes those.)
 */
internal class PackLook private constructor(val shape: PackShape?, val size: Float, private val look: ColorLook) {
    /** The same for the same look, in every process (a pack's stamp holds it). */
    val id: String = (shape?.id ?: "-") + ":" + size

    /**
     * Icon [src] as the pack has it, [side] px square. [cut]: its library has it cut to the system's icon shape, [plate] at
     * that side, for a pack without a shape of its own.
     */
    fun draw(src: Bitmap, side: Int, cut: Boolean, plate: () -> Bitmap?): Bitmap = look.draw(src, side, cut) { plate() }

    companion object {
        /** Begins the names pictures drawn with a look are cached under: another one when ColorLook.draw changes. */
        const val VERSION = "look1-"

        /** The look pack [r] gives its icons; null: every icon as it is (a Monet pack's are sized as glyphs, IconPackExport.configFor). */
        fun of(r: IconPackExport.Record): PackLook? =
            if (r.style != IconPackExport.Style.COLOR) null else of(r.shape.takeIf { r.cut && it != PackShape.OPEN }, r.size)

        fun of(shape: PackShape?, size: Float): PackLook? = ColorLook.of(shape?.cutPath, size, false)?.let { PackLook(shape, size, it) }
    }
}

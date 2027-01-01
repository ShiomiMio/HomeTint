// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import androidx.annotation.WorkerThread
import androidx.core.graphics.createBitmap
import java.io.File
import moe.shiomi.hometint.core.OwnIcon
import moe.shiomi.hometint.core.Resolver

/**
 * The icons of apps here a colour pack has none for, as the pack made for this phone holds them (OwnIcon): only of apps
 * whose icon a launcher, which knows no more than the pack's plate, mask and scale, would leave the plate around.
 * [factor]: the scale to tell launchers, so that the other apps' icons reach past the shape's edge.
 */
internal class OwnIcons private constructor(private val frames: List<OwnIcon.Frame>, val factor: Float) {
    /** App [e]'s icon in the pack (PNG); null when a launcher draws it as well, or it changes by itself. */
    @WorkerThread
    fun of(ctx: Context, e: AppEntry): ByteArray? = runCatching {
        val pm = ctx.packageManager
        // (A calendar's icon for each day and a clock's turning hands are the launcher's to draw.)
        if (Resolver.dayIconsArray(pm, e.info) != 0) return null
        if (pm.getApplicationInfo(e.pkg, PackageManager.GET_META_DATA).metaData?.containsKey(CLOCK) == true) return null
        val icon = Resolver.fixedIcon(pm, e.info) ?: return null
        val frame = frames[IconPacks.Fallback.backIndex(e.pkg, frames.size)]
        if (OwnIcon.fallsShort(icon, frame)) Store.png(OwnIcon.draw(icon, frame, false)) else null
    }.getOrNull()

    companion object {
        /** Launcher3's meta-data of an app whose icon is a live clock. */
        private const val CLOCK = "com.android.launcher3.LEVEL_PER_TICK_ICON_ROUND"

        /** The side the icons are drawn at (px). */
        private const val SIDE = PackShape.PACK_SIDE

        /** For a pack that draws apps it has no icon for as [f] says; null when it doesn't mean their icons to fill its shape. */
        @WorkerThread
        fun of(f: PackExtras.Fallback): OwnIcons? {
            fun picture(id: String): Bitmap? = File(Store.colorsDir, "$id.png").takeIf { it.isFile }?.let { BitmapFactory.decodeFile(it.path) }?.let { b ->
                if (b.width == SIDE && b.height == SIDE) b
                else createBitmap(SIDE, SIDE).also { Canvas(it).drawBitmap(b, null, Rect(0, 0, SIDE, SIDE), Paint(Paint.FILTER_BITMAP_FLAG)) }
            }
            val mask = f.mask?.let(::picture) ?: return null
            val upon = f.upon?.let(::picture)
            val frames = f.backs.mapNotNull(::picture).map { OwnIcon.Frame.of(it, mask, upon, f.scale) ?: return null }
            return if (frames.isEmpty()) null else OwnIcons(frames, OwnIcon.factor(frames[0].hole, f.scale))
        }
    }
}

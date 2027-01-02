// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.RectF
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.core.content.edit
import java.io.File
import moe.shiomi.hometint.app.data.Previews
import moe.shiomi.hometint.core.IconRender

/**
 * The ART+ plate and glyph scale as the launcher renders them. This app can't call the ColorOS icon builder
 * (hidden API at target SDK 37), so the hook reports both and previews use them; until then previews use the
 * system icon mask.
 */
object LauncherShape {
    private const val FILE = "launcher_plate.png"
    @Volatile
    private var plate: Bitmap? = null
    @Volatile
    private var loaded = false
    @Volatile
    private var room: RectF? = null

    /** How often the launcher reported another shape since the app started: pages showing previews read them again. */
    val changes = mutableIntStateOf(0)

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("shape", Context.MODE_PRIVATE)

    /** [room]: where in the plate a Monet glyph goes (Keys.B_ROOM); null: all over it. */
    fun store(ctx: Context, png: ByteArray, glyphScale: Float, room: FloatArray?) {
        // (Called from status refreshes: an I/O error here must not end the app. Under the lock plate() loads with, so a
        // load running meanwhile can't put the file from before back.)
        val changed = runCatching { synchronized(this) { storeLocked(ctx, png, glyphScale, room?.let(::roomText).orEmpty()) } }.getOrDefault(false)
        if (changed) {
            Previews.clear()
            Snapshot.withMutableSnapshot { changes.intValue++ }
        }
    }

    private fun roomText(r: FloatArray): String = r.joinToString(" ")

    /** That text as the part of the plate, its side 1; null for all of it, and for anything else. */
    private fun roomOf(text: String): RectF? {
        val (x, y, half) = text.split(' ').mapNotNull { it.toFloatOrNull() }.takeIf { it.size == 3 } ?: return null
        return if (x in 0f..1f && y in 0f..1f && half >= 0.05f && half < 0.5f) RectF(x - half, y - half, x + half, y + half) else null
    }

    /** True when the plate changed. */
    private fun storeLocked(ctx: Context, png: ByteArray, glyphScale: Float, roomText: String): Boolean {
        val f = File(ctx.filesDir, FILE)
        // Unchanged since the last query: keep the caches.
        if (f.isFile && f.length() == png.size.toLong() && f.readBytes().contentEquals(png) &&
            prefs(ctx).getFloat("glyph_scale", 1f) == glyphScale && prefs(ctx).getString("room", "") == roomText
        ) {
            return false
        }
        // (Its size read first: whatever answers is decoded only when it is a square of a plate's size.)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(png, 0, png.size, bounds)
        if (bounds.outWidth != bounds.outHeight || bounds.outWidth !in 32..1024) return false
        val b = BitmapFactory.decodeByteArray(png, 0, png.size) ?: return false
        if (b.width != b.height || b.width !in 32..1024) return false
        val tmp = File.createTempFile(FILE + ".", ".tmp", ctx.filesDir)
        try {
            tmp.writeBytes(png)
            java.nio.file.Files.move(tmp.toPath(), f.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                java.nio.file.StandardCopyOption.ATOMIC_MOVE)
        } finally {
            tmp.delete()
        }
        prefs(ctx).edit {
            putFloat("glyph_scale", glyphScale)
            putString("room", roomText)
        }
        room = roomOf(roomText)
        plate = b
        loaded = true
        IconRender.setFallbackGlyphScale(glyphScale)
        return true
    }

    /** The launcher's plate, or null before the launcher has reported one. */
    fun plate(ctx: Context): Bitmap? {
        if (!loaded) {
            synchronized(this) {
                if (!loaded) {
                    plate = BitmapFactory.decodeFile(File(ctx.filesDir, FILE).path)
                    IconRender.setFallbackGlyphScale(prefs(ctx).getFloat("glyph_scale", 1f))
                    room = roomOf(prefs(ctx).getString("room", "").orEmpty())
                    loaded = true
                }
            }
        }
        return plate
    }

    /** Where in [plate] a Monet glyph goes, the plate's side 1; null: all over it. */
    fun room(ctx: Context): RectF? {
        plate(ctx)
        return room
    }
}

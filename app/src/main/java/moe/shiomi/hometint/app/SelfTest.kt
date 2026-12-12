// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.os.SystemClock
import androidx.core.graphics.createBitmap
import java.io.File
import moe.shiomi.hometint.app.data.Apps
import moe.shiomi.hometint.app.data.Previews
import moe.shiomi.hometint.app.data.Store
import moe.shiomi.hometint.core.IconRender
import moe.shiomi.hometint.format.bestEffort

/** Off-screen check of the preview pipeline (called from adb through StatusProvider; writes PNGs to cache/selftest). */
// Reads ColorOS' icon loader (framework internal) for the diagnostic report.
@SuppressLint("PrivateApi")
object SelfTest {
    fun run(ctx: Context, count: Int): String {
        val out = StringBuilder()
        val dir = File(ctx.cacheDir, "selftest").apply { deleteRecursively(); mkdirs() }
        fun save(b: Bitmap?, name: String) {
            if (b == null) return
            bestEffort { File(dir, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }
        }
        val size = (48 * ctx.resources.displayMetrics.density).toInt()
        val t0 = SystemClock.elapsedRealtime()
        val plate = Previews.plate(ctx, size)
        out.append("renderer=").append(IconRender.renderer())
            .append(" plate=").append(plate?.let { "%.2f".format(IconRender.coverage(it)) })
            .append(" size=").append(size).append('\n')
        save(plate, "plate")
        fun drawn(d: android.graphics.drawable.Drawable?, name: String) {
            if (d == null) return out.append(name).append(" null\n").let { }
            val b = createBitmap(size, size)
            d.setBounds(0, 0, size, size)
            d.draw(android.graphics.Canvas(b))
            out.append(name).append(' ').append(d.javaClass.name).append(" cov=%.2f".format(IconRender.coverage(b))).append('\n')
            save(b, name)
        }
        // System colour roles vs the tonal palettes they should come from (OEMs sometimes leave roles at baseline).
        fun hex(id: Int) = runCatching { "%08X".format(ctx.getColor(id)) }.getOrDefault("-")
        val r = android.R.color::class.java
        for (name in listOf(
            "system_primary_container_light", "system_primary_container_dark", "system_tertiary_container_light",
            "system_tertiary_container_dark", "system_on_tertiary_container_light", "system_on_tertiary_container_dark",
            "system_secondary_container_light", "system_secondary_container_dark", "system_error_container_light",
            "system_error_container_dark", "system_surface_container_light", "system_surface_container_dark",
            "system_accent1_100", "system_accent1_700", "system_accent2_100", "system_accent2_700",
            "system_accent3_100", "system_accent3_700", "system_accent3_900", "system_accent3_10",
        )) {
            val id = runCatching { r.getField(name).getInt(null) }.getOrNull()
            out.append(name).append('=').append(id?.let { hex(it) } ?: "n/a").append('\n')
        }
        drawn(runCatching { ctx.packageManager.getApplicationIcon(ctx.packageName) }.getOrNull(), "own_icon")
        runCatching {
            val c = Class.forName("android.app.OplusUXIconLoaderImpl")
            val loader = c.getMethod("getLoader").invoke(null)
            val cfg = loader.javaClass.getMethod("getIconConfig").invoke(loader)
            out.append("config ").append(cfg.javaClass.name).append('\n')
            for (m in cfg.javaClass.methods.sortedBy { it.name }) {
                if (m.parameterCount != 0 || m.declaringClass == Any::class.java) continue
                if (!(m.name.startsWith("get") || m.name.startsWith("is"))) continue
                val v = runCatching { m.invoke(cfg) }.getOrElse { "!" + it.javaClass.simpleName }
                val s = if (v is android.graphics.Path) {
                    val r = android.graphics.RectF(); v.computeBounds(r, true); "Path$r"
                } else v.toString().take(80)
                out.append("  ").append(m.name).append('=').append(s).append('\n')
            }
        }.onFailure { out.append("config error ").append(it).append('\n') }
        val apps = Apps.load(ctx)
        apps.firstOrNull()?.let { e ->
            val b = Previews.drawerIcon(ctx, e, size)
            out.append("drawer_").append(e.pkg).append(if (b == null) " null" else " ok").append('\n')
            save(b, "drawer_" + e.pkg)
        }
        out.append("apps=").append(apps.size).append(" load=").append(SystemClock.elapsedRealtime() - t0).append("ms\n")
        val rules = Store.previewRules()
        for (e in apps.take(count)) {
            val t = SystemClock.elapsedRealtime()
            val r = runCatching { Previews.forApp(ctx, e, rules, size) }
            val res = r.getOrNull()
            out.append(e.pkg).append(' ')
                .append(res?.source ?: r.exceptionOrNull()).append(' ')
                .append(res?.bitmap?.let { "cov=%.2f".format(IconRender.coverage(it)) } ?: "null")
                .append(' ').append(SystemClock.elapsedRealtime() - t).append("ms\n")
            save(res?.bitmap, e.pkg)
        }
        out.append("renderer=").append(IconRender.renderer())
        return out.toString()
    }
}

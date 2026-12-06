// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.drawable.Drawable
import androidx.annotation.WorkerThread
import androidx.core.graphics.createBitmap
import java.io.File
import moe.shiomi.hometint.core.GenMode
import moe.shiomi.hometint.core.MonoGenerator
import moe.shiomi.hometint.core.Resolver

/** Glyphs turned into masks (white on transparent, 108 dp canvas) for saving into an icon library. */
object Glyphs {
    enum class Kind { NATIVE, SYSTEM, GENERATED }

    @WorkerThread
    fun mask(ctx: Context, entry: AppEntry, kind: Kind, mode: GenMode): ByteArray? = when (kind) {
        Kind.NATIVE -> Resolver.nativeMono(ctx.packageManager, entry.info)?.let(::render)
        Kind.SYSTEM -> Resolver.systemRedrawFile(entry.pkg, entry.component.className)?.let(::file)
        Kind.GENERATED -> MonoGenerator.fromDrawable(Resolver.rawIcon(ctx.packageManager, entry.info), mode)?.let(Store::png)
    }

    /** The glyph a "from another app" rule borrows; [arg] is "package[/Activity]". */
    @WorkerThread
    fun borrowedApp(ctx: Context, arg: String): ByteArray? = runCatching {
        Resolver.foreignMono(ctx.packageManager, arg.substringBefore('/'), arg.substringAfter('/', "").ifEmpty { null })
    }.getOrNull()?.let(::render)

    /** The glyph a "from another redraw" rule borrows. */
    @WorkerThread
    fun borrowedRedraw(pkg: String): ByteArray? = Resolver.systemRedrawFile(pkg, null)?.let(::file)

    /** [d] as a white mask on the 108 dp canvas (PNG), [size] pixels a side. */
    fun render(d: Drawable, size: Int = MonoGenerator.CANVAS): ByteArray {
        val b = createBitmap(size, size)
        d.mutate().colorFilter = PorterDuffColorFilter(0xFFFFFFFF.toInt(), PorterDuff.Mode.SRC_IN)
        d.setBounds(0, 0, size, size)
        d.draw(Canvas(b))
        return Store.png(b)
    }

    private fun file(f: File): ByteArray? =
        BitmapFactory.decodeFile(f.path)?.let { MonoGenerator.fromImportedMono(it) }?.let(Store::png)
}

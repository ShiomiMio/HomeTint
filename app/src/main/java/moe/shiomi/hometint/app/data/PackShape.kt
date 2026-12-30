// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import androidx.core.graphics.PathParser
import androidx.core.graphics.createBitmap
import java.io.ByteArrayOutputStream

/**
 * The shape a HomeTint icon pack gives its icons on OriginOS (vivo's OriginOS 7, since its December 2026 update: launcher
 * 17.0.0.454). Each pack has its own (IconPackExport.Record.shape).
 * Its framework (com.vivo.content.iconsplit.ThirdPartyIconPackHelper) draws a pack's icons itself: an adaptive or other
 * drawn icon is cut by the pack's `<iconmask>` (drawn DST_OUT: opaque where the icon goes), and an app the pack has no
 * icon for is cut by it too and put on the pack's `<iconback>`. A pack without either gets vivo's own (a squircle and a
 * white squircle), so every icon of a HomeTint pack came out a squircle there. Picture icons are shown as they are.
 * It reads the icon map from assets/appfilter.xml only, where a chosen shape is written (IconPackBuild); launchers that
 * read the compiled map (res/xml) first, as most do, don't see it.
 * [OPEN] (vivo's own name for icons without a common shape; colour packs only) cuts none of the pack's icons: that map
 * names a picture for each icon that is drawn (layers, clocks), beside the drawn one. The mask and back plate stay
 * vivo's, so apps the pack has no icon for are cut as with [SYSTEM].
 */
enum class PackShape(val id: String, val pathData: String?) {
    SYSTEM("system", null),
    CIRCLE("circle", "M50 0A50 50,0,1,1 50 100A50 50,0,1,1 50 0Z"),

    // The other shapes Launcher3 offers (ShapesProvider: square, four-sided cookie, arch), on its 100 × 100 canvas.
    SQUARE(
        "square",
        "M53.689 0.82 L53.689 .82 C67.434 .82 74.306 .82 79.758 2.978 87.649 6.103 93.897 12.351 97.022 20.242 99.18 25.694 " +
            "99.18 32.566 99.18 46.311 V53.689 C99.18 67.434 99.18 74.306 97.022 79.758 93.897 87.649 87.649 93.897 79.758 " +
            "97.022 74.306 99.18 67.434 99.18 53.689 99.18 H46.311 C32.566 99.18 25.694 99.18 20.242 97.022 12.351 93.897 6.103 " +
            "87.649 2.978 79.758 .82 74.306 .82 67.434 .82 53.689 L.82 46.311 C.82 32.566 .82 25.694 2.978 20.242 6.103 12.351 " +
            "12.351 6.103 20.242 2.978 25.694 .82 32.566 .82 46.311 .82Z",
    ),
    COOKIE(
        "four_sided_cookie",
        "M39.888,4.517C46.338 7.319 53.662 7.319 60.112 4.517L63.605 3C84.733 -6.176 106.176 15.268 97 36.395L95.483 39.888" +
            "C92.681 46.338 92.681 53.662 95.483 60.112L97 63.605C106.176 84.732 84.733 106.176 63.605 97L60.112 95.483" +
            "C53.662 92.681 46.338 92.681 39.888 95.483L36.395 97C15.267 106.176 -6.176 84.732 3 63.605L4.517 60.112" +
            "C7.319 53.662 7.319 46.338 4.517 39.888L3 36.395C -6.176 15.268 15.267 -6.176 36.395 3Z",
    ),
    ARCH(
        "arch",
        "M50 0C77.614 0 100 22.386 100 50C100 85.471 100 86.476 99.9 87.321 99.116 93.916 93.916 99.116 87.321 99.9 86.476 100 " +
            "85.471 100 83.46 100H16.54C14.529 100 13.524 100 12.679 99.9 6.084 99.116 .884 93.916 .1 87.321 0 86.476 0 85.471 " +
            "0 83.46L0 50C0 22.386 22.386 0 50 0Z",
    ),

    OPEN("open", null);

    /** The shape across [size] × [size] px; null for [SYSTEM] and [OPEN]. */
    fun path(size: Int): Path? {
        return scaled(pathData ?: return null, size)
    }

    /** The shape in white on transparent, [size] px square (null without a [path]): a preview's plate, the pack's back plate. */
    fun plate(size: Int): Bitmap? {
        return draw(pathData ?: return null, size)
    }

    /** As [plate], for a pack whose icons are cut to the shape themselves (PackLook): [SYSTEM] is a rounded square then too. */
    fun cutPlate(size: Int): Bitmap? = if (this == SYSTEM) draw(SQUIRCLE, size) else plate(size)

    /** The pack's `<iconmask>`: opaque black outside the shape, clear inside it, as vivo's own mask is drawn. */
    fun mask(size: Int): Bitmap? {
        val p = path(size) ?: return null
        return createBitmap(size, size).also { b ->
            val c = Canvas(b)
            c.drawColor(Color.BLACK)
            c.drawPath(p, Paint(Paint.ANTI_ALIAS_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR) })
        }
    }

    companion object {
        /** Android's own squircle (its icon shape of that name), close to the one vivo gives a pack without a shape. */
        private const val SQUIRCLE = "M50,0 C10,0 0,10 0,50 0,90 10,100 50,100 90,100 100,90 100,50 100,10 90,0 50,0 Z"

        internal fun scaled(path: String, size: Int): Path =
            PathParser.createPathFromPathData(path).apply { transform(Matrix().apply { setScale(size / 100f, size / 100f) }) }

        internal fun draw(path: String, size: Int): Bitmap = createBitmap(size, size)
            .also { Canvas(it).drawPath(scaled(path, size), Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }) }

        fun of(s: String?) = entries.firstOrNull { it.id == s } ?: SYSTEM

        /** The shapes a pack can have: [OPEN] only for [colour] icons (a Monet icon without its plate is a bare glyph). */
        fun choices(colour: Boolean): List<PackShape> = entries.filter { it != OPEN || colour }

        /** The side of a pack's mask and back plate, as vivo's own (it scales them to 80 dp at most). */
        const val PACK_SIDE = 320

        /** [b] as a PNG file. */
        fun png(b: Bitmap): ByteArray = ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()

        /**
         * PNG [png] ([width] × [height] px) as a compiled nine-patch: an npTc chunk after its header, as aapt2 writes one
         * (stretching nothing anyone draws: one stretchable column and row, no padding, no colours). vivo decodes a pack's
         * mask and back plate as pictures (BitmapFactory.decodeResource), which keeps the pixels and ignores the chunk;
         * ColorOS, which reads the same map, takes them only as BitmapDrawables, and a nine-patch loads as a
         * NinePatchDrawable, so there apps the pack has no icon for stay as ColorOS draws them.
         */
        fun ninePatch(png: ByteArray, width: Int, height: Int): ByteArray {
            // (Res_png_9patch: 4 bytes of counts, 3 offsets the reader fills in, 4 paddings, then the divs and colours,
            // big-endian; its size must be exact or the picture doesn't decode.)
            val data = java.nio.ByteBuffer.allocate(32 + 4 * (2 + 2 + 9))
            data.put(0).put(2).put(2).put(9)
            data.putInt(0).putInt(0)
            repeat(4) { data.putInt(0) }
            data.putInt(0)
            data.putInt(0).putInt(width).putInt(0).putInt(height)
            repeat(9) { data.putInt(1) } // Res_png_9patch::NO_COLOR
            val chunk = chunk("npTc", data.array())
            // (After IHDR, which a PNG starts with: 8-byte signature, then 4 length + 4 type + 13 data + 4 CRC.)
            val at = 8 + 25
            require(png.size > at && String(png, 12, 4, Charsets.US_ASCII) == "IHDR") { "not a PNG" }
            return png.copyOfRange(0, at) + chunk + png.copyOfRange(at, png.size)
        }

        /**
         * [b] as a nine-patch's source (a .9.png): a 1 px transparent border, the top and left edges marked black across
         * the whole picture, as ninePatch's chunk has it.
         */
        fun ninePatchSource(b: Bitmap): Bitmap = createBitmap(b.width + 2, b.height + 2).also { out ->
            val c = Canvas(out)
            c.drawBitmap(b, 1f, 1f, null)
            val black = Paint().apply { color = Color.BLACK }
            c.drawRect(1f, 0f, b.width + 1f, 1f, black)
            c.drawRect(0f, 1f, 1f, b.height + 1f, black)
        }

        private fun chunk(type: String, data: ByteArray): ByteArray {
            val t = type.toByteArray(Charsets.US_ASCII)
            val crc = java.util.zip.CRC32().apply { update(t); update(data) }.value
            return java.nio.ByteBuffer.allocate(12 + data.size).putInt(data.size).put(t).put(data).putInt(crc.toInt()).array()
        }

        /**
         * Whether this phone draws icon packs as above: the framework has vivo's icon-pack code, and the launcher lists
         * packs (17.0.0.454, December 2026; 17.0.0.422 had the code but no list, so no pack could be chosen). Not on
         * tablets: the same launcher neither opens its icon settings there nor keeps a pack.
         */
        fun supported(ctx: Context): Boolean = supported ?: (
            framework && !tablet &&
                runCatching {
                    androidx.core.content.pm.PackageInfoCompat.getLongVersionCode(ctx.packageManager.getPackageInfo(VIVO_LAUNCHER, 0)) >= VIVO_LISTS_PACKS
                }.getOrDefault(false)
            ).also { if (it) supported = true }

        // (The framework only changes with the system: asked once.)
        private val framework by lazy { runCatching { Class.forName("com.vivo.content.iconsplit.ThirdPartyIconPackHelper", false, null) }.isSuccess }

        /** The launcher's own test for a tablet. */
        private val tablet by lazy { SystemThemes.prop("ro.vivo.device.type") == "tablet" }

        // (Only a yes is kept: the launcher may be updated to one that lists packs while HomeTint runs.)
        @Volatile
        private var supported: Boolean? = null

        private const val VIVO_LAUNCHER = "com.bbk.launcher2"
        private const val VIVO_LISTS_PACKS = 170000454L

        /** Whether the pack screen offers the shape: as set in Settings, else where the launcher cuts packs' icons to it. */
        fun offered(ctx: Context): Boolean = moe.shiomi.hometint.app.UiPrefs.originShapes ?: supported(ctx)

        /** vivo's setting naming the icon pack chosen (Settings.Secure; any app may read it, it isn't one Android declares). */
        const val VIVO_PACK_SETTING = "third_icon_pack_package"

        /** The icon pack chosen in vivo's settings; null when none is. */
        fun launcherPack(ctx: Context): String? =
            runCatching { android.provider.Settings.Secure.getString(ctx.contentResolver, VIVO_PACK_SETTING) }.getOrNull()?.takeIf { it.isNotBlank() }

        /**
         * The shape previews show icons in: on OriginOS, that of the HomeTint pack chosen in the launcher, when it has
         * one; else null (the system's).
         */
        @androidx.annotation.WorkerThread
        fun preview(ctx: Context): PackShape? {
            if (!supported(ctx)) return null
            val chosen = launcherPack(ctx) ?: return null
            // (Asked for every preview drawn: the records are read again only when the choice or the records change.)
            val key = chosen + "/" + IconPackExport.recordsTick.intValue
            lastPreview?.let { (k, shape) -> if (k == key) return shape }
            val shape = IconPackExport.records(ctx).firstOrNull { it.pkg == chosen }?.shape?.takeIf { it.pathData != null }
            lastPreview = key to shape
            return shape
        }

        @Volatile
        private var lastPreview: Pair<String, PackShape?>? = null
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import android.graphics.Bitmap
import androidx.annotation.WorkerThread
import androidx.core.graphics.scale
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.LuminanceSource
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.multi.qrcode.QRCodeMultiReader
import com.google.zxing.qrcode.QRCodeReader
import moe.shiomi.hometint.format.QrCode
import moe.shiomi.hometint.format.bestEffort

/**
 * Payment codes as QR Code text ([moe.shiomi.hometint.format.Support.Kind.QR]): read from a picked picture with ZXing
 * (reading only), and drawn again from the text with :format's own [QrCode], at level L (codes are kept and shown on
 * screens, rarely damaged; fewer, larger modules scan more easily): square modules, a 4-module quiet zone, dark on light
 * in both themes (scanners often fail on light-on-dark codes).
 */
object QrPictures {
    /** The quiet zone the standard asks for around a symbol, in modules. */
    const val QUIET = 4
    private const val DARK = 0xFF000000.toInt()
    private const val LIGHT = 0xFFFFFFFF.toInt()

    /** Sides (the longer one, px) a picture is read at: first smaller (quicker), then larger when nothing was found. */
    private val READ_SIDES = intArrayOf(1280, 2048)

    private val HINTS = mapOf(
        DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
        DecodeHintType.TRY_HARDER to true,
        // (Byte mode without an ECI: read as UTF-8, as our own codes and most payment codes are written.)
        DecodeHintType.CHARACTER_SET to "UTF-8",
    )

    /** A drawn code: [side] × [side] px, ARGB, row by row. */
    class Raster(val side: Int, val pixels: IntArray)

    /**
     * [text] as a QR Code at level L, about [target] px a side: whole pixels a module (at least one), the quiet zone
     * included, black on white.
     */
    fun raster(text: String, target: Int): Raster {
        val q = QrCode.encode(text, QrCode.Ecl.L)
        val modules = q.size + 2 * QUIET
        val scale = maxOf(1, target / modules)
        val side = modules * scale
        val pixels = IntArray(side * side) { LIGHT }
        for (y in 0 until q.size) for (x in 0 until q.size) {
            if (!q.dark(x, y)) continue
            val top = (y + QUIET) * scale
            val left = (x + QUIET) * scale
            for (dy in 0 until scale) pixels.fill(DARK, (top + dy) * side + left, (top + dy) * side + left + scale)
        }
        return Raster(side, pixels)
    }

    /** [raster] as a bitmap. */
    fun bitmap(text: String, target: Int): Bitmap = raster(text, target).let { Bitmap.createBitmap(it.pixels, it.side, it.side, Bitmap.Config.ARGB_8888) }

    /** [raster] as a PNG of our own (for an exported pack, where the template shows a payment code picture). */
    @WorkerThread
    fun png(text: String, target: Int): ByteArray = Store.png(bitmap(text, target))

    /**
     * Each pixel of [argb] as its luminance (0..255), drawn on white first: a code with a transparent background (dark
     * modules on nothing) reads as dark on light.
     */
    fun luminance(argb: IntArray): ByteArray = ByteArray(argb.size) { i ->
        val c = argb[i]
        val a = c ushr 24
        val y = (((c shr 16) and 0xFF) * 299 + ((c shr 8) and 0xFF) * 587 + (c and 0xFF) * 114) / 1000
        ((y * a + 255 * (255 - a)) / 255).toByte()
    }

    /**
     * The texts of the QR Codes found in a picture ([luminance], [width] × [height]): every code, each text once; looked
     * for again in the inverted picture (light modules on dark) when none was found. Empty when there is none.
     */
    fun decode(luminance: ByteArray, width: Int, height: Int): Set<String> {
        require(width > 0 && height > 0 && luminance.size >= width * height)
        val source = PlanarYUVLuminanceSource(luminance, width, height, 0, 0, width, height, false)
        return find(source).ifEmpty { find(source.invert()) }
    }

    /** The one QR Code's text in [luminance] (see [decode]); null when there is none, or more than one. */
    fun single(luminance: ByteArray, width: Int, height: Int): String? = decode(luminance, width, height).singleOrNull()

    private fun find(source: LuminanceSource): Set<String> {
        val bitmap = BinaryBitmap(HybridBinarizer(source))
        val found = LinkedHashSet<String>()
        // (ZXing reports "not found" and a broken symbol by exceptions; a picture is never worth a crash.)
        bestEffort { QRCodeMultiReader().decodeMultiple(bitmap, HINTS).forEach { r -> r.text?.let(found::add) } }
        // (The multiple reader passes over some single codes the plain reader finds.)
        if (found.isEmpty()) bestEffort { QRCodeReader().decode(bitmap, HINTS).text?.let(found::add) }
        return found
    }

    /** The one QR Code's text in [picture] (see [decode]), read at a few sizes; null when there is none, or more than one. */
    @WorkerThread
    fun single(picture: Bitmap): String? {
        val long = maxOf(picture.width, picture.height)
        if (long <= 0) return null
        for (side in READ_SIDES) {
            val f = minOf(1f, side.toFloat() / long)
            val b = if (f < 1f) picture.scale((picture.width * f).toInt().coerceAtLeast(1), (picture.height * f).toInt().coerceAtLeast(1)) else picture
            val argb = IntArray(b.width * b.height)
            b.getPixels(argb, 0, b.width, 0, 0, b.width, b.height)
            val found = decode(luminance(argb), b.width, b.height)
            if (found.isNotEmpty() || f >= 1f) return found.singleOrNull()
        }
        return null
    }
}

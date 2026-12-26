// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.provider.OpenableColumns
import androidx.annotation.WorkerThread
import androidx.core.graphics.createBitmap
import java.nio.ByteBuffer
import java.util.zip.GZIPInputStream

/**
 * A picture the user picks for an icon (an app's Monet or colour icon, an icon of a library), read for the crop page:
 * any picture the system decodes (PNG, JPEG, WebP, GIF, BMP, ICO, HEIF, AVIF and others, the first frame of an
 * animation), a macOS icon (ICNS, its largest picture) or a vector one (SVG, compressed SVGZ, an Android vector
 * drawable's XML), drawn at most [WORK_SIDE] px on its longer side.
 */
object PictureImport {
    /**
     * What the file picker offers: pictures, XML for vector drawables (which have no picture type of their own), and
     * files of no known type, as many systems give .icns and .svgz files.
     */
    val TYPES = arrayOf("image/*", "text/xml", "application/xml", "application/octet-stream", "application/gzip", "application/x-gzip")

    /** Whether a dropped item of [mime] can be one. */
    fun accepts(mime: String): Boolean = mime.startsWith("image/") || mime in TYPES

    /** The longer side the picture is read at (cropping and the icons made from it need no more). */
    const val WORK_SIDE = 2048

    /** The longer side a vector picture is drawn at. */
    private const val VECTOR_SIDE = 1024

    /** The smallest picture taken, on either side. */
    const val MIN_SIDE = 16

    /**
     * The most pixels taken: more than the largest phone photos have (200 MP). (Not a library picture's side,
     * [Libraries.MAX_IMAGE_SIDE]: an ordinary photo is larger, and is read smaller than it is.)
     */
    private const val MAX_PIXELS = 250_000_000L

    /** [uri]'s picture, or why it can't be used: unreadable, too large ([Libraries.TooLargeException]), not one HomeTint can read. */
    @WorkerThread
    fun read(ctx: Context, uri: Uri): Result<Bitmap> = runCatching {
        val bytes = (ctx.contentResolver.openInputStream(uri) ?: error("no stream")).use { Libraries.readLimited(it, Libraries.MAX_IMAGE_BYTES) }
            ?: throw Libraries.TooLargeException("over " + Libraries.MAX_IMAGE_BYTES + " bytes")
        decode(bytes) ?: error("not a picture HomeTint can read (" + bytes.size + " bytes, starts with " +
            bytes.take(8).joinToString(" ") { "%02x".format(java.util.Locale.ROOT, it) } + ")")
    }

    /** The file's name as the provider gives it (the icon's name where one is kept). */
    @WorkerThread
    fun name(ctx: Context, uri: Uri): String? = runCatching {
        ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull()

    @WorkerThread
    fun decode(bytes: ByteArray): Bitmap? {
        val plain = if (gzipped(bytes)) gunzip(bytes) ?: return null else bytes
        val b = when {
            VectorArt.looksLikeXml(plain) -> VectorArt.read(plain)?.let { VectorRender.render(it, VECTOR_SIDE) }
            Icns.looksLike(plain) -> when (val p = Icns.largest(plain)) {
                is Icns.Png -> raster(p.bytes)
                is Icns.Pixels -> createBitmap(p.side, p.side).apply { setPixels(p.px, 0, p.side, 0, 0, p.side, p.side) }
                null -> null
            }
            else -> raster(plain)
        }
        return b?.takeIf { it.width >= MIN_SIDE && it.height >= MIN_SIDE }
    }

    private fun gzipped(b: ByteArray) = b.size > 2 && b[0] == 0x1F.toByte() && b[1] == 0x8B.toByte()

    /** A gzip file's content (an .svgz), at most as large as a picture file may be. */
    private fun gunzip(b: ByteArray): ByteArray? = runCatching {
        GZIPInputStream(b.inputStream()).use { Libraries.readLimited(it, Libraries.MAX_IMAGE_BYTES) }
    }.getOrNull()

    private fun raster(bytes: ByteArray): Bitmap? = runCatching {
        val b = ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) { d, info, _ ->
            d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val w = info.size.width
            val h = info.size.height
            // (A small file can declare an enormous picture: refused before it is decoded.)
            if (w.toLong() * h > MAX_PIXELS) throw Libraries.TooLargeException("$w × $h px")
            val max = maxOf(w, h)
            if (max > WORK_SIDE) d.setTargetSampleSize((max + WORK_SIDE - 1) / WORK_SIDE)
        }
        // (Wide-gamut and 16-bit pictures decode in their own configs: the icons are 8-bit ARGB.)
        if (b.config == Bitmap.Config.ARGB_8888) b else b.copy(Bitmap.Config.ARGB_8888, false)
    }.getOrElse { if (it is Libraries.TooLargeException) throw it else null }
}

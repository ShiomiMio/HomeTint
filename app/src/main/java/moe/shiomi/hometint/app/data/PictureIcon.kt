// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.InsetDrawable
import androidx.annotation.WorkerThread
import androidx.core.graphics.createBitmap
import androidx.core.graphics.drawable.toDrawable
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import moe.shiomi.hometint.core.GenMode
import moe.shiomi.hometint.core.IconRender
import moe.shiomi.hometint.core.MonoGenerator

/**
 * Icons made from a cropped picture (the crop page's square): with its background removed (the subject alone, see
 * [cutout]) or filling the whole icon, background and all (the picture cut by the icon's shape, see [mask]), and the
 * preview the crop page shows of them.
 */
object PictureIcon {
    /** What the picture is for. */
    enum class Kind { GENERATE, MONO, COLOR }

    /** How the square becomes the icon: its subject alone, or all of it filling the icon. */
    enum class Fit { CUTOUT, FILL }

    /** Where the subject goes in the icon: where the square shows it, or centred and sized as generated glyphs are. */
    enum class Place { FRAMED, CENTRE }

    /** How far apart (of 255) two tones' mean lightness must be to stay two tones. */
    private const val MIN_APART = 40

    /** Half the band of lightness levels (of 255) over which one tone fades into the next. */
    private const val EDGE = 3f

    /** The safe zone's inset from the 108 dp layer's edge: (108 − 66) / 2 dp. */
    private const val SAFE_INSET = 21f / 108f

    /** Colour channels' largest step between neighbours that still counts as the same background. */
    private const val STEP = 18

    /** The same for a pixel beside the subject, where only a flat background goes on (see [removeBackground]). */
    private const val FLAT_STEP = 2

    /** Opaque enough to be background (or subject); fainter pixels are left as they are. */
    private const val OPAQUE = 128

    /**
     * [b] without its background: the opaque part reaching the picture's edge whose colour changes only gradually
     * (flat colours and gradients) becomes transparent, the subject it surrounds stays. [b] itself when there is no
     * such part, or when it would leave nothing.
     */
    @WorkerThread
    fun cutout(b: Bitmap): Bitmap {
        val w = b.width
        val h = b.height
        val px = IntArray(w * h)
        b.getPixels(px, 0, w, 0, 0, w, h)
        if (!removeBackground(px, w, h)) return b
        val out = createBitmap(w, h)
        out.setPixels(px, 0, w, 0, 0, w, h)
        return out
    }

    /**
     * Makes the background of [px] ([w] × [h] ARGB) transparent (see [cutout]), softening the subject's edge where it
     * blends into it; false (and [px] unchanged) when nothing, or everything, would go.
     */
    fun removeBackground(px: IntArray, w: Int, h: Int): Boolean {
        val n = w * h
        if (n == 0) return false
        val bg = BooleanArray(n)
        val queue = IntArray(n)
        val around = IntArray(4)
        var head = 0
        var tail = 0
        fun seed(i: Int) {
            if (!bg[i] && px[i] ushr 24 >= OPAQUE) {
                bg[i] = true
                queue[tail++] = i
            }
        }
        for (x in 0 until w) {
            seed(x)
            seed((h - 1) * w + x)
        }
        for (y in 0 until h) {
            seed(y * w)
            seed(y * w + w - 1)
        }
        while (head < tail) {
            val i = queue[head++]
            val x = i % w
            val y = i / w
            around[0] = if (x > 0) i - 1 else -1
            around[1] = if (x < w - 1) i + 1 else -1
            around[2] = if (y > 0) i - w else -1
            around[3] = if (y < h - 1) i + w else -1
            // At the subject's edge (a neighbour far apart) only a flat background goes on: where a round subject's edge
            // runs level, its smoothed pixels lead from the background into the subject in small steps along the edge.
            var limit = STEP
            for (j in around) if (j >= 0 && px[j] ushr 24 >= OPAQUE && step(px[i], px[j]) > STEP) limit = FLAT_STEP
            for (j in around) if (j >= 0 && !bg[j] && px[j] ushr 24 >= OPAQUE && step(px[i], px[j]) <= limit) {
                bg[j] = true
                queue[tail++] = j
            }
        }
        // (A picture that is all background, a plain colour or a smooth photo, has no subject to keep. Of its own pixels:
        // what lies outside a picture that isn't square is transparent.)
        if (tail == 0 || tail > px.count { it ushr 24 >= OPAQUE } * 97L / 100) return false
        // The subject's edge pixels that are part background (antialiasing): fainter the closer they are to it.
        for (i in 0 until n) {
            if (bg[i]) continue
            val x = i % w
            val y = i / w
            var nearest = Int.MAX_VALUE
            if (x > 0 && bg[i - 1]) nearest = minOf(nearest, step(px[i], px[i - 1]))
            if (x < w - 1 && bg[i + 1]) nearest = minOf(nearest, step(px[i], px[i + 1]))
            if (y > 0 && bg[i - w]) nearest = minOf(nearest, step(px[i], px[i - w]))
            if (y < h - 1 && bg[i + w]) nearest = minOf(nearest, step(px[i], px[i + w]))
            if (nearest == Int.MAX_VALUE || nearest >= 4 * STEP) continue
            val keep = (nearest - STEP).toFloat() / (3 * STEP)
            val a = Math.round((px[i] ushr 24) * keep.coerceIn(0f, 1f))
            px[i] = (a shl 24) or (px[i] and 0xFFFFFF)
        }
        for (i in 0 until n) if (bg[i]) px[i] = 0
        return true
    }

    /** The largest difference of two colours' channels. */
    private fun step(a: Int, b: Int): Int = max(
        abs((a shr 16 and 0xFF) - (b shr 16 and 0xFF)),
        max(abs((a shr 8 and 0xFF) - (b shr 8 and 0xFF)), abs((a and 0xFF) - (b and 0xFF))),
    )

    /**
     * The Monet glyph [crop] makes. With [Fit.CUTOUT], generated by [mode] (or taken as a monochrome picture,
     * [Kind.MONO]) and centred as generated glyphs are, or [placed][Place.FRAMED] where the subject is in the square.
     * With [Fit.FILL], the whole picture in the glyph's tones (see [tones]) covering the icon's visible area, its
     * background included.
     */
    @WorkerThread
    fun mask(crop: Bitmap, kind: Kind, mode: GenMode, fit: Fit, place: Place): Bitmap? {
        if (fit == Fit.FILL) {
            val w = crop.width
            val h = crop.height
            val px = IntArray(w * h)
            crop.getPixels(px, 0, w, 0, 0, w, h)
            tones(px)
            val picture = createBitmap(w, h)
            picture.setPixels(px, 0, w, 0, 0, w, h)
            val size = MonoGenerator.CANVAS
            val out = createBitmap(size, size)
            // The square is what the icon's mask shows: the 72 dp viewport, the middle two thirds of the 108 dp layer.
            // Its edges carry on into the outer 18 dp, which Android keeps for masking, parallax and pulsing effects
            // (developer.android.com, "Adaptive icons"), so no launcher's effect uncovers an edge.
            val inset = size / 6f
            val m = Matrix()
            m.setScale((size - 2 * inset) / w, (size - 2 * inset) / h)
            m.postTranslate(inset, inset)
            val paint = Paint(Paint.FILTER_BITMAP_FLAG)
            paint.shader = BitmapShader(picture, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply { setLocalMatrix(m) }
            Canvas(out).drawPaint(paint)
            return out
        }
        // A monochrome picture's own alpha is its glyph (an opaque one is generated as any picture is). Centred, it is
        // sized as generated glyphs are, not taken as laid out on the 108 dp layer: the square is the subject's, not
        // a layer's, so its edges would fall outside the part the icon's mask shows.
        val glyph = when {
            kind != Kind.MONO -> MonoGenerator.fromBitmap(crop, mode)
            MonoGenerator.hasTransparency(crop) -> MonoGenerator.fromBitmap(crop, GenMode.SILHOUETTE)
            else -> MonoGenerator.fromImportedMono(crop)
        } ?: return null
        return if (place == Place.FRAMED) framed(glyph, crop) ?: glyph else glyph
    }

    /**
     * [px] (ARGB) as the glyph's tones, in place, as flat as a themed icon's single tint wants them: the picture's
     * lightness split into up to three tones (multi-level Otsu): the darkest is the glyph (the dark ink on a light
     * theme's light plate), the lightest the plate, and a middle one, such as a coloured background, half of each. Tones
     * that are hardly apart (one gradient) stay one; the edges between them are smoothed over a few levels.
     */
    fun tones(px: IntArray) {
        val hist = LongArray(256)
        val lum = IntArray(px.size)
        for (i in px.indices) {
            val c = px[i]
            lum[i] = (0.2126f * (c shr 16 and 0xFF) + 0.7152f * (c shr 8 and 0xFF) + 0.0722f * (c and 0xFF)).roundToInt().coerceIn(0, 255)
            if (c ushr 24 >= OPAQUE) hist[lum[i]]++
        }
        val (e1, e2) = edges(hist)
        for (i in px.indices) {
            val l = lum[i].toFloat()
            val ink = when {
                e1.isNaN() -> 1f - smooth(l, e2)
                e2.isNaN() -> 1f - smooth(l, e1)
                else -> 1f - 0.5f * smooth(l, e1) - 0.5f * smooth(l, e2)
            }
            px[i] = (((px[i] ushr 24) * ink).roundToInt() shl 24) or 0xFFFFFF
        }
    }

    private fun smooth(l: Float, edge: Float): Float {
        val x = ((l - (edge - EDGE)) / (2 * EDGE)).coerceIn(0f, 1f)
        return x * x * (3 - 2 * x)
    }

    /**
     * The lightness at which [hist]'s dark tone turns into its middle one and the middle into the light one: halfway
     * between the tones' means (not at Otsu's split, which sits against one of them). A tone too close to its
     * neighbour joins it, its edge given as NaN.
     */
    private fun edges(hist: LongArray): Pair<Float, Float> {
        val count = LongArray(257)
        val sum = DoubleArray(257)
        for (v in 0..255) {
            count[v + 1] = count[v] + hist[v]
            sum[v + 1] = sum[v] + v.toDouble() * hist[v]
        }
        fun mean(a: Int, b: Int) = (sum[b + 1] - sum[a]) / (count[b + 1] - count[a])
        fun score(a: Int, b: Int): Double {
            val n = count[b + 1] - count[a]
            return if (n == 0L) 0.0 else (sum[b + 1] - sum[a]).let { it * it / n }
        }
        var best = -1.0
        var t1 = -1
        var t2 = -1
        for (a in 0 until 254) {
            if (count[a + 1] == 0L) continue
            for (b in a + 1 until 255) {
                if (count[b + 1] == count[a + 1] || count[256] == count[b + 1]) continue
                val v = score(0, a) + score(a + 1, b) + score(b + 1, 255)
                if (v > best) {
                    best = v
                    t1 = a
                    t2 = b
                }
            }
        }
        // (A plain picture has no tones to tell apart: its own lightness, in three steps.)
        val plain = 85f to 170f
        if (t1 < 0) return plain
        val dark = mean(0, t1).toFloat()
        val middle = mean(t1 + 1, t2).toFloat()
        val light = mean(t2 + 1, 255).toFloat()
        return when {
            middle - dark < MIN_APART && light - middle < MIN_APART -> plain
            // (Joined, the two are one tone, whose edge with the third is halfway from their mean.)
            middle - dark < MIN_APART -> Float.NaN to (mean(0, t2).toFloat() + light) / 2
            light - middle < MIN_APART -> (dark + mean(t1 + 1, 255).toFloat()) / 2 to Float.NaN
            else -> (dark + middle) / 2 to (middle + light) / 2
        }
    }

    /**
     * [glyph] moved and sized so it sits in the icon's safe zone as the opaque part of [crop] sits in the square;
     * null when either is empty.
     */
    private fun framed(glyph: Bitmap, crop: Bitmap): Bitmap? {
        val s = opaqueBounds(crop) ?: return null
        val g = opaqueBounds(glyph) ?: return null
        val size = glyph.width
        // The square is the 66 dp safe zone of the 108 dp layer, the part no launcher's mask cuts, which is also the
        // largest a logo may be (developer.android.com, "Adaptive icons"): a subject filling it is never clipped.
        val inset = size * SAFE_INSET
        val visible = size - 2 * inset
        val kx = visible / crop.width
        val ky = visible / crop.height
        val target = RectF(inset + s.left * kx, inset + s.top * ky, inset + s.right * kx, inset + s.bottom * ky)
        val k = minOf(target.width() / g.width(), target.height() / g.height())
        val m = Matrix()
        m.setTranslate(-g.centerX(), -g.centerY())
        m.postScale(k, k)
        m.postTranslate(target.centerX(), target.centerY())
        val out = createBitmap(size, glyph.height)
        Canvas(out).drawBitmap(glyph, m, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
        return out
    }

    /** The bounds of [b]'s opaque part, or null if it has none. */
    private fun opaqueBounds(b: Bitmap): RectF? {
        val w = b.width
        val h = b.height
        val px = IntArray(w * h)
        b.getPixels(px, 0, w, 0, 0, w, h)
        var left = w
        var top = h
        var right = -1
        var bottom = -1
        for (y in 0 until h) for (x in 0 until w) {
            if (px[y * w + x] ushr 24 < OPAQUE) continue
            if (x < left) left = x
            if (x > right) right = x
            if (y < top) top = y
            if (y > bottom) bottom = y
        }
        return if (right < 0) null else RectF(left.toFloat(), top.toFloat(), right + 1f, bottom + 1f)
    }

    /**
     * [crop] made into the icon of [kind] at [size] px, drawn as the app's previews draw it: a Monet icon at [scale] on
     * the themed plate, or a colour icon (cut to the system shape when [shaped]).
     */
    @WorkerThread
    fun preview(ctx: Context, crop: Bitmap, kind: Kind, mode: GenMode, fit: Fit, place: Place, scale: Float, shaped: Boolean, size: Int): Bitmap? =
        runCatching {
            when (kind) {
                Kind.COLOR -> {
                    val png = Libraries.normalizeColor(crop) ?: return null
                    val image = BitmapFactory.decodeByteArray(png, 0, png.size) ?: return null
                    val plate = Previews.plate(ctx, size)
                    IconRender.renderColor(ctx, image, size, shaped, plate?.let { IconRender.opaqueSquare(it) }, plate)
                }
                else -> {
                    val glyph = (mask(crop, kind, mode, fit, place) ?: return null).toDrawable(ctx.resources)
                    // (As the launcher draws a rule's size: Resolver's inset.)
                    Previews.themed(ctx, if (scale == 1f) glyph else InsetDrawable(glyph, (1f - scale) / 2f), size)
                }
            }
        }.getOrNull()
}

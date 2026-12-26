// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import androidx.core.graphics.PathParser
import androidx.core.graphics.createBitmap
import androidx.core.graphics.withSave
import kotlin.math.roundToInt

/** Draws a [VectorArt] into a picture. */
object VectorRender {
    /** [art] drawn with its longest side [side] px, on transparency; null if nothing could be drawn. */
    fun render(art: VectorArt, side: Int): Bitmap? {
        val k = side / maxOf(art.width, art.height)
        val w = (art.width * k).roundToInt().coerceAtLeast(1)
        val h = (art.height * k).roundToInt().coerceAtLeast(1)
        val out = createBitmap(w, h)
        val canvas = Canvas(out)
        canvas.scale(k, k)
        var drawn = 0
        for (s in art.shapes) {
            val path = pathOf(s.path) ?: continue
            path.fillType = if (s.evenOdd) Path.FillType.EVEN_ODD else Path.FillType.WINDING
            canvas.withSave {
                for (clip in s.clips) clipOf(clip)?.let { clipPath(it) }
                concat(matrix(s.transform))
                val bounds = RectF().also { path.computeBounds(it, true) }
                s.fill?.let { p ->
                    drawPath(path, paint(p, bounds).apply { style = Paint.Style.FILL })
                    drawn++
                }
                s.stroke?.let { p ->
                    drawPath(path, paint(p, bounds).apply {
                        style = Paint.Style.STROKE
                        strokeWidth = s.strokeWidth
                        strokeCap = when (s.cap) {
                            VectorArt.Cap.ROUND -> Paint.Cap.ROUND
                            VectorArt.Cap.SQUARE -> Paint.Cap.SQUARE
                            VectorArt.Cap.BUTT -> Paint.Cap.BUTT
                        }
                        strokeJoin = when (s.join) {
                            VectorArt.Join.ROUND -> Paint.Join.ROUND
                            VectorArt.Join.BEVEL -> Paint.Join.BEVEL
                            VectorArt.Join.MITER -> Paint.Join.MITER
                        }
                        strokeMiter = s.miter
                    })
                    drawn++
                }
            }
        }
        return out.takeIf { drawn > 0 }
    }

    private fun matrix(a: VectorArt.Affine) = Matrix().apply { setValues(floatArrayOf(a.a, a.c, a.e, a.b, a.d, a.f, 0f, 0f, 1f)) }

    /** Path data [d], or null when the parser can't read it: left out then, as browsers leave out what they can't draw. */
    private fun pathOf(d: String): Path? = runCatching { PathParser.createPathFromPathData(VectorArt.arcFlags(d)) }.getOrNull()

    /** A clip's parts joined (each in the canvas's starting coordinates); null when none of them can be read (it would clip everything). */
    private fun clipOf(parts: List<VectorArt.ClipPart>): Path? {
        val out = Path()
        var read = 0
        for (part in parts) {
            val p = pathOf(part.path) ?: continue
            read++
            p.fillType = if (part.evenOdd) Path.FillType.EVEN_ODD else Path.FillType.WINDING
            p.transform(matrix(part.transform))
            out.op(p, Path.Op.UNION)
        }
        return out.takeIf { read > 0 || parts.isEmpty() }
    }

    private fun paint(p: VectorArt.Paint, bounds: RectF): Paint {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        when (p) {
            is VectorArt.Paint.Solid -> paint.color = p.argb
            is VectorArt.Paint.Linear -> {
                val colors = colors(p.stops)
                paint.shader = LinearGradient(p.x1, p.y1, p.x2, p.y2, colors.first, colors.second, tile(p.spread)).also {
                    it.setLocalMatrix(space(p.userSpace, p.transform, bounds))
                }
            }
            is VectorArt.Paint.Radial -> {
                val colors = colors(p.stops)
                paint.shader = RadialGradient(p.cx, p.cy, p.r.coerceAtLeast(1e-4f), colors.first, colors.second, tile(p.spread)).also {
                    it.setLocalMatrix(space(p.userSpace, p.transform, bounds))
                }
            }
            is VectorArt.Paint.Sweep -> {
                val colors = colors(p.stops)
                paint.shader = SweepGradient(p.cx, p.cy, colors.first, colors.second)
            }
        }
        return paint
    }

    /** A gradient's space: the shape's bounds (0..1 across them) unless it is in user space, then its own transform. */
    private fun space(userSpace: Boolean, t: VectorArt.Affine, bounds: RectF): Matrix {
        val m = Matrix()
        if (!userSpace) {
            m.setScale(bounds.width().coerceAtLeast(1e-4f), bounds.height().coerceAtLeast(1e-4f))
            m.postTranslate(bounds.left, bounds.top)
        }
        m.preConcat(matrix(t))
        return m
    }

    /** The stops' colours and positions (at least two, as the shaders take). */
    private fun colors(stops: List<VectorArt.Stop>): Pair<IntArray, FloatArray> {
        val s = if (stops.size == 1) listOf(stops[0].copy(offset = 0f), stops[0].copy(offset = 1f)) else stops
        return s.map { it.argb }.toIntArray() to s.map { it.offset }.toFloatArray()
    }

    private fun tile(s: VectorArt.Spread) = when (s) {
        VectorArt.Spread.PAD -> Shader.TileMode.CLAMP
        VectorArt.Spread.REFLECT -> Shader.TileMode.MIRROR
        VectorArt.Spread.REPEAT -> Shader.TileMode.REPEAT
    }
}

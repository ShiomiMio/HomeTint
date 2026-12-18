// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.format

import kotlin.math.abs
import kotlin.math.floor

/**
 * The parts of a HyperOS theme that are not pictures as they are: the icon shape its icons module gives as an SVG path
 * (transform_config.xml's ConfigIconMask, drawn here as a mask picture) and a clock's dial and hands as its dynamic
 * icon's MAML manifest places them (worked out here, placed by the caller's [HwtTheme.Pictures]).
 */
internal object HyperOsParts {
    /** transform_config.xml in a HyperOS icons module. */
    const val TRANSFORM_CONFIG = "transform_config.xml"

    /** The side the icon shape is drawn at. */
    const val MASK_SIDE = 256

    private val ICON_MASK = Regex("<Config\\s+name\\s*=\\s*\"ConfigIconMask\"\\s+value\\s*=\\s*\"([^\"]{1,8192})\"")

    /** ConfigIconMask's path (in a 100 × 100 box) in [config] (transform_config.xml); null when it has none. */
    fun iconMaskPath(config: ByteArray): String? = ICON_MASK.find(String(config, Charsets.UTF_8))?.groupValues?.get(1)

    /**
     * SVG path [d] (M, L, H, V, C, S, Q, T, Z, each absolute or relative; in a 100 × 100 box) filled white on
     * transparency at [side] px a side (non-zero rule, edges smoothed), as a PNG; null when the path has anything else
     * (arcs) or covers nothing.
     */
    fun maskPng(d: String, side: Int = MASK_SIDE): ByteArray? {
        val polys = flatten(d) ?: return null
        val k = side / 100.0
        val edges = ArrayList<DoubleArray>()
        for (p in polys) {
            if (p.size < 6) continue
            val n = p.size / 2
            for (i in 0 until n) {
                val j = (i + 1) % n
                val y0 = p[2 * i + 1] * k
                val y1 = p[2 * j + 1] * k
                if (y0 == y1) continue
                edges += doubleArrayOf(p[2 * i] * k, y0, p[2 * j] * k, y1)
            }
        }
        if (edges.isEmpty()) return null
        val cover = FloatArray(side * side)
        val sub = 4
        val xs = ArrayList<Pair<Double, Int>>()
        for (row in 0 until side) for (s in 0 until sub) {
            val y = row + (s + 0.5) / sub
            xs.clear()
            for (e in edges) {
                val (x0, y0, x1, y1) = e
                val up = y1 < y0
                val lo = if (up) y1 else y0
                val hi = if (up) y0 else y1
                if (y < lo || y >= hi) continue
                xs += (x0 + (y - y0) / (y1 - y0) * (x1 - x0)) to (if (up) -1 else 1)
            }
            if (xs.size < 2) continue
            xs.sortBy { it.first }
            var winding = 0
            for (i in 0 until xs.size - 1) {
                winding += xs[i].second
                if (winding != 0) span(cover, row * side, side, xs[i].first, xs[i + 1].first, 1f / sub)
            }
        }
        val argb = IntArray(side * side) { i ->
            val a = (cover[i].coerceIn(0f, 1f) * 255f + 0.5f).toInt()
            (a shl 24) or 0xffffff
        }
        if (argb.none { (it ushr 24) != 0 }) return null
        return PngCompress.encode(side, side, argb)
    }

    /** Adds [weight] times how much of each pixel of a row (from [at], [side] wide) lies between [a] and [b]. */
    private fun span(cover: FloatArray, at: Int, side: Int, a: Double, b: Double, weight: Float) {
        val x0 = a.coerceIn(0.0, side.toDouble())
        val x1 = b.coerceIn(0.0, side.toDouble())
        if (x1 <= x0) return
        val first = floor(x0).toInt()
        val last = minOf(side - 1, floor(x1).toInt())
        for (x in first..last) {
            val c = minOf(x1, x + 1.0) - maxOf(x0, x.toDouble())
            if (c > 0) cover[at + x] += (c * weight).toFloat()
        }
    }

    /** [d] as closed polygons (x, y pairs); curves in 16 straight pieces each. Null for anything it can't read. */
    internal fun flatten(d: String): List<DoubleArray>? {
        val tokens = Regex("[MmLlHhVvCcSsQqTtZz]|[-+]?(?:\\d+\\.?\\d*|\\.\\d+)(?:[eE][-+]?\\d+)?").findAll(d).map { it.value }.toList()
        // (Anything left between the tokens but separators: a command this doesn't draw, as an arc.)
        if (d.replace(Regex("[MmLlHhVvCcSsQqTtZz]|[-+]?(?:\\d+\\.?\\d*|\\.\\d+)(?:[eE][-+]?\\d+)?|[\\s,]"), "").isNotEmpty()) return null
        val polys = ArrayList<DoubleArray>()
        var cur = ArrayList<Double>()
        var x = 0.0
        var y = 0.0
        var sx = 0.0
        var sy = 0.0
        // (The last control point, for S and T.)
        var cx = 0.0
        var cy = 0.0
        var last = ' '
        var i = 0
        var cmd = ' '
        fun close() {
            if (cur.size >= 6) polys += cur.toDoubleArray()
            cur = ArrayList()
        }
        fun to(nx: Double, ny: Double) {
            if (cur.isEmpty()) { cur += x; cur += y }
            cur += nx; cur += ny
            x = nx; y = ny
        }
        fun cubic(x1: Double, y1: Double, x2: Double, y2: Double, x3: Double, y3: Double) {
            val x0 = x
            val y0 = y
            for (s in 1..16) {
                val t = s / 16.0
                val u = 1 - t
                to(u * u * u * x0 + 3 * u * u * t * x1 + 3 * u * t * t * x2 + t * t * t * x3,
                    u * u * u * y0 + 3 * u * u * t * y1 + 3 * u * t * t * y2 + t * t * t * y3)
            }
            cx = x2; cy = y2
        }
        fun quad(x1: Double, y1: Double, x2: Double, y2: Double) {
            val x0 = x
            val y0 = y
            for (s in 1..16) {
                val t = s / 16.0
                val u = 1 - t
                to(u * u * x0 + 2 * u * t * x1 + t * t * x2, u * u * y0 + 2 * u * t * y1 + t * t * y2)
            }
            cx = x1; cy = y1
        }
        fun num(): Double? = tokens.getOrNull(i)?.toDoubleOrNull()?.also { i++ }
        if (tokens.size > 20_000) return null
        while (i < tokens.size) {
            val t = tokens[i]
            if (t.length == 1 && t[0].isLetter()) {
                cmd = t[0]
                i++
                if (cmd == 'Z' || cmd == 'z') {
                    close()
                    x = sx; y = sy
                    last = cmd
                    continue
                }
            } else if (cmd == ' ' || cmd == 'Z' || cmd == 'z') return null
            val rel = cmd.isLowerCase()
            val ox = if (rel) x else 0.0
            val oy = if (rel) y else 0.0
            when (cmd.uppercaseChar()) {
                'M' -> {
                    val nx = (num() ?: return null) + ox
                    val ny = (num() ?: return null) + oy
                    close()
                    x = nx; y = ny; sx = nx; sy = ny
                    // (Pairs after a move are lines.)
                    cmd = if (rel) 'l' else 'L'
                }
                'L' -> { val nx = (num() ?: return null) + ox; to(nx, (num() ?: return null) + oy) }
                'H' -> to((num() ?: return null) + ox, y)
                'V' -> to(x, (num() ?: return null) + oy)
                'C' -> {
                    val a = DoubleArray(6) { (num() ?: return null) + if (it % 2 == 0) ox else oy }
                    cubic(a[0], a[1], a[2], a[3], a[4], a[5])
                }
                'S' -> {
                    val a = DoubleArray(4) { (num() ?: return null) + if (it % 2 == 0) ox else oy }
                    val smooth = last.uppercaseChar() == 'C' || last.uppercaseChar() == 'S'
                    cubic(if (smooth) 2 * x - cx else x, if (smooth) 2 * y - cy else y, a[0], a[1], a[2], a[3])
                }
                'Q' -> {
                    val a = DoubleArray(4) { (num() ?: return null) + if (it % 2 == 0) ox else oy }
                    quad(a[0], a[1], a[2], a[3])
                }
                'T' -> {
                    val nx = (num() ?: return null) + ox
                    val ny = (num() ?: return null) + oy
                    val smooth = last.uppercaseChar() == 'Q' || last.uppercaseChar() == 'T'
                    quad(if (smooth) 2 * x - cx else x, if (smooth) 2 * y - cy else y, nx, ny)
                }
                else -> return null
            }
            last = cmd
        }
        close()
        return polys.takeIf { it.isNotEmpty() }
    }

    // ---- clocks ----------------------------------------------------------------------------------------------------

    /** What a clock's manifest draws: one picture, where, and how it turns. */
    internal class Placed(val src: String, val left: Double, val top: Double, val role: LibraryZip.ClockRole)

    /** A clock as its manifest draws it: on a [width] × [height] canvas, [parts] from the bottom up. */
    internal class Clock(val width: Int, val height: Int, val parts: List<Placed>)

    /** Elements a clock's manifest may have for it to be read: pictures, and commands that only set its frame rate. */
    private val CLOCK_TAGS = setOf("Icon", "Image", "ExternalCommands", "Trigger", "FrameRateCommand")
    private val TAG = Regex("<([A-Za-z][\\w.]*)")
    private val IMAGE = Regex("<Image\\b([^>]*)>")
    private val ATTR = Regex("([A-Za-z]+)\\s*=\\s*\"([^\"]*)\"")
    private val ICON = Regex("<Icon\\b([^>]*)>")

    /**
     * The clock [manifest] (a layer's fancy/manifest.xml) draws, each picture's size from [size] (its name in the
     * manifest's folder -> width and height, null when missing): a dial (pictures that don't turn, under the hands, the
     * first only) and hands that turn about the canvas's centre with the hour, minute or second and point at 12 at
     * 12:00:00. Null for anything else: other elements (text, groups, variables), pictures sized, faded or hidden by the
     * manifest, a picture that doesn't turn over a hand, a hand turning about another point or by any other rule.
     */
    fun clock(manifest: ByteArray, size: (String) -> Pair<Int, Int>?): Clock? {
        val text = String(manifest, Charsets.UTF_8).replace(Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL), "")
            .replace(Regex("<\\?.*?\\?>", RegexOption.DOT_MATCHES_ALL), "")
        if (TAG.findAll(text).any { it.groupValues[1] !in CLOCK_TAGS }) return null
        val icon = ICON.find(text)?.let { attrs(it.groupValues[1]) } ?: return null
        val w = icon["width"]?.let { eval(it) }?.toInt() ?: return null
        val h = icon["height"]?.let { eval(it) }?.toInt() ?: return null
        if (w !in LibraryZip.MIN_IMAGE_SIDE..LibraryZip.MAX_IMAGE_SIDE || h !in LibraryZip.MIN_IMAGE_SIDE..LibraryZip.MAX_IMAGE_SIDE) return null
        val parts = ArrayList<Placed>()
        for (m in IMAGE.findAll(text)) {
            val a = attrs(m.groupValues[1].removeSuffix("/"))
            if (a.keys.any { it !in IMAGE_ATTRS }) return null
            val src = a["src"]?.takeIf { s -> s.isNotEmpty() && '/' !in s && '\\' !in s && !s.startsWith(".") } ?: return null
            val (iw, ih) = size(src) ?: return null
            val x = eval(a["x"] ?: "0") ?: return null
            val y = eval(a["y"] ?: "0") ?: return null
            val left = x - when (a["align"] ?: "left") { "left" -> 0.0; "center" -> iw / 2.0; "right" -> iw.toDouble(); else -> return null }
            val top = y - when (a["alignV"] ?: "top") { "top" -> 0.0; "center" -> ih / 2.0; "bottom" -> ih.toDouble(); else -> return null }
            val rotation = a["rotation"]
            val role = if (rotation == null || eval(rotation) == 0.0) LibraryZip.ClockRole.BACKGROUND else {
                // (Turned by the time: pointing at 12 at 12:00:00, about the canvas's centre.)
                if (eval(rotation, TIME_ZERO) != 0.0) return null
                val role = when {
                    "#hour" in rotation -> LibraryZip.ClockRole.HOUR
                    "#minute" in rotation -> LibraryZip.ClockRole.MINUTE
                    "#second" in rotation -> LibraryZip.ClockRole.SECOND
                    else -> return null
                }
                val px = eval(a["pivotX"] ?: return null) ?: return null
                val py = eval(a["pivotY"] ?: return null) ?: return null
                if (abs(left + px - w / 2.0) > 1.5 || abs(top + py - h / 2.0) > 1.5) return null
                role
            }
            if (role == LibraryZip.ClockRole.BACKGROUND && parts.isNotEmpty()) return null
            parts += Placed(src, left, top, role)
        }
        val roles = parts.map { it.role }
        if (LibraryZip.ClockRole.HOUR !in roles || LibraryZip.ClockRole.MINUTE !in roles || roles.toSet().size != roles.size) return null
        return Clock(w, h, parts)
    }

    private val IMAGE_ATTRS = setOf("src", "x", "y", "align", "alignV", "pivotX", "pivotY", "rotation", "name")

    /** Each time variable at 12:00:00. */
    private val TIME_ZERO = mapOf("hour12" to 0.0, "hour24" to 0.0, "minute" to 0.0, "second" to 0.0, "msec" to 0.0)

    private fun attrs(s: String): Map<String, String> = ATTR.findAll(s).associate { it.groupValues[1] to HwtTheme.unescape(it.groupValues[2]) }

    /**
     * Arithmetic expression [s] (numbers, + − × ÷, brackets, "#name" variables from [vars]) worked out; null for anything
     * else (functions, other variables, a division by zero).
     */
    internal fun eval(s: String, vars: Map<String, Double> = emptyMap()): Double? {
        if (s.length > 200) return null
        var i = 0
        fun skip() { while (i < s.length && s[i].isWhitespace()) i++ }
        fun expr(): Double? {
            fun atom(): Double? {
                skip()
                if (i >= s.length) return null
                val c = s[i]
                return when {
                    c == '(' -> { i++; val v = expr() ?: return null; skip(); if (i < s.length && s[i] == ')') { i++; v } else null }
                    c == '-' -> { i++; atom()?.let { -it } }
                    c == '+' -> { i++; atom() }
                    c == '#' -> {
                        val start = ++i
                        while (i < s.length && (s[i].isLetterOrDigit() || s[i] == '_')) i++
                        vars[s.substring(start, i)]
                    }
                    c.isDigit() || c == '.' -> {
                        val start = i
                        while (i < s.length && (s[i].isDigit() || s[i] == '.')) i++
                        s.substring(start, i).toDoubleOrNull()
                    }
                    else -> null
                }
            }
            fun term(): Double? {
                var v = atom() ?: return null
                while (true) {
                    skip()
                    if (i >= s.length || (s[i] != '*' && s[i] != '/')) return v
                    val op = s[i++]
                    val r = atom() ?: return null
                    v = if (op == '*') v * r else if (r == 0.0) return null else v / r
                }
            }
            var v = term() ?: return null
            while (true) {
                skip()
                if (i >= s.length || (s[i] != '+' && s[i] != '-')) return v
                val op = s[i++]
                val r = term() ?: return null
                v = if (op == '+') v + r else v - r
            }
        }
        val v = expr() ?: return null
        skip()
        return if (i == s.length && v.isFinite()) v else null
    }
}

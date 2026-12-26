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

    // ---- live icons ------------------------------------------------------------------------------------------------

    /** What a picture of a live icon is: drawn as it is, a hand turned by the time, or the picture of the day of the month. */
    internal enum class Role { STILL, HOUR, MINUTE, SECOND, DAY }

    /**
     * A picture of a live icon where its manifest draws it: [src] (a path in the theme's tree), its top left corner at
     * ([left], [top]) on the icon's canvas, and what it is. The day's picture: [days], the 31 pictures in order ([src]
     * the first), each placed by its own size as the manifest aligns it ([dayLeft]).
     */
    internal class Placed(val src: String, val left: Double, val top: Double, val role: Role, val days: List<String> = emptyList(),
                          private val x: Double = 0.0, private val y: Double = 0.0, private val alignX: Double = 0.0, private val alignY: Double = 0.0) {
        /** Where day picture [width] × [height] has its top left corner. */
        fun dayLeft(width: Int, height: Int): Pair<Double, Double> = (x - alignX * width) to (y - alignY * height)

        /** It on a canvas that starts at ([dx], [dy]) of this one. */
        fun from(dx: Double, dy: Double) = Placed(src, left - dx, top - dy, role, days, x - dx, y - dy, alignX, alignY)
    }

    /**
     * A live icon as HyperOS draws it: on a [width] × [height] canvas, [parts] from the bottom up (the layers shown as
     * still pictures, then those its manifests draw); the time its hands show as they are ([hour], [minute],
     * [second]; [angles]: the angle from 12 each hand's picture points at as it is); the colours (ARGB) of the weekday
     * and date text a calendar writes, when it does.
     */
    internal class Live(val width: Int, val height: Int, val parts: List<Placed>, val hour: Int, val minute: Int, val second: Int,
                        val angles: Map<Role, Double>, val weekday: Int?, val date: Int?) {
        val isClock: Boolean get() = parts.any { it.role == Role.HOUR } && parts.any { it.role == Role.MINUTE }
        val isCalendar: Boolean get() = !isClock

        /** It cut to its middle, [w] × [h]. */
        fun middle(w: Int, h: Int) =
            Live(w, h, parts.map { it.from((width - w) / 2.0, (height - h) / 2.0) }, hour, minute, second, angles, weekday, date)
    }

    /** The side of what shows of a layered live icon [side] px a side: an adaptive icon's layers, whose middle two thirds show. */
    internal fun shownSide(side: Int): Int = Math.round(side * 2 / 3.0).toInt()

    /** The three forms of live icons in a theme's tree and the folder each keeps an app's in. */
    internal enum class Form(val folder: String) {
        LAYERED("layer_animating_icons/"), FANCY("fancy_icons/"), ANIMATING("animating_icons/");
    }

    /**
     * The live icon of [name] in [form] under [prefix] ("" or "nightmode/") of a theme's dynamic icons, as HyperOS draws
     * it: in the layered form, the middle ([shownSide]) of each layer of config.xml in order (one shown only as a still
     * picture: its quiet/quietImage.png; else what its fancy/manifest.xml draws); in the others, what its one manifest draws.
     * [read] gives a file of the tree (null when missing), [size] a picture's width and height. A clock (an hour and a
     * minute hand, each at most once) or a calendar (the picture or the text of the day, once, and no hands); null for
     * anything else or anything drawn otherwise than [manifest] reads.
     */
    fun live(prefix: String, form: Form, name: String, read: (String) -> ByteArray?, size: (String) -> Pair<Int, Int>?): Live? {
        val root = prefix + form.folder + name + "/"
        val drawn = ArrayList<Drawn>()
        var width = 0
        var height = 0
        val stills = ArrayList<Pair<Int, String>>()
        when (form) {
            Form.LAYERED -> {
                val config = read(root + "config.xml")?.let { String(it, Charsets.UTF_8) } ?: return null
                val vars = VARIABLE.findAll(config).associate { it.groupValues[1] to it.groupValues[2] }
                val layers = vars.keys.mapNotNull { LAYER.matchEntire(it)?.groupValues?.get(1)?.toIntOrNull() }.sorted()
                if (layers.isEmpty() || layers.size > MAX_LAYERS) return null
                for (i in layers) {
                    val folder = vars["layer$i"]?.takeIf { FOLDER.matches(it) } ?: return null
                    if (vars["layer_only_quiet$i"] == "true") {
                        stills += drawn.size to root + folder + "/quiet/quietImage.png"
                    } else {
                        val path = root + folder + "/fancy/"
                        drawn += manifest(read(path + "manifest.xml") ?: return null, path, size) ?: return null
                    }
                }
            }
            Form.FANCY -> drawn += manifest(read(root + "manifest.xml") ?: return null, root, size) ?: return null
            Form.ANIMATING -> drawn += manifest(read(root + "fancy/manifest.xml") ?: return null, root + "fancy/", size) ?: return null
        }
        for (d in drawn) {
            if (width == 0) { width = d.width; height = d.height }
            if (d.width != width || d.height != height) return null
        }
        for ((_, src) in stills) {
            val (w, h) = size(src) ?: return null
            if (width == 0) { width = w; height = h }
            if (w != width || h != height) return null
        }
        if (width == 0) return null
        // The layers in order: a still one where it stands among those drawn.
        val parts = ArrayList<Placed>()
        val angles = HashMap<Role, Pair<Double, Double>>()
        var weekday: Int? = null
        var date: Int? = null
        var s = 0
        for ((i, d) in drawn.withIndex()) {
            while (s < stills.size && stills[s].first <= i) parts += Placed(stills[s++].second, 0.0, 0.0, Role.STILL)
            parts += d.parts
            for ((role, a) in d.angles) if (angles.put(role, a) != null) return null
            weekday = d.weekday ?: weekday
            date = d.date ?: date
        }
        while (s < stills.size) parts += Placed(stills[s++].second, 0.0, 0.0, Role.STILL)
        if (parts.size > MAX_PARTS) return null
        val roles = parts.map { it.role }.filter { it != Role.STILL }
        if (roles.toSet().size != roles.size) return null
        val clock = Role.HOUR in roles && Role.MINUTE in roles
        val calendar = Role.DAY in roles || date != null
        if (clock == calendar || (calendar && (roles.any { it != Role.DAY } || (Role.DAY in roles && date != null)))) return null
        if (!clock && (Role.HOUR in roles || Role.MINUTE in roles)) return null
        // The time the hands show as they are: each points (−its turn at 12:00:00) from 12.
        fun shown(role: Role, per: Double): Int? {
            val (turn, _) = angles[role] ?: return 0
            val a = Math.floorMod(Math.round(-turn * 1000), 360_000L) / 1000.0
            return Math.round(a / per).toInt().takeIf { abs(it * per - a) < 1.0 || abs(it * per - a - 360) < 1.0 }
        }
        val minute = (shown(Role.MINUTE, 6.0) ?: return null) % 60
        val second = (shown(Role.SECOND, 6.0) ?: return null) % 60
        val hour = angles[Role.HOUR]?.let { (turn, perMinute) ->
            val a = Math.floorMod(Math.round(-turn * 1000), 360_000L) / 1000.0 - perMinute * minute
            val h = Math.round(a / 30).toInt()
            h.takeIf { abs(h * 30 - a) < 1.0 }?.let { Math.floorMod(it, 12) }
        } ?: if (clock) return null else 0
        val shownAngles = angles.mapValues { (_, a) -> Math.floorMod(Math.round(-a.first * 1000), 360_000L) / 1000.0 }
        val whole = Live(width, height, parts, hour, minute, second, shownAngles, weekday, date)
        return if (form == Form.LAYERED) whole.middle(shownSide(width), shownSide(height)) else whole
    }

    /** What one manifest draws: its canvas, its pictures, its hands' turns at 12:00:00 (and an hour hand's per minute). */
    private class Drawn(val width: Int, val height: Int, val parts: List<Placed>, val angles: Map<Role, Pair<Double, Double>>,
                        val weekday: Int?, val date: Int?)

    /**
     * Elements a live icon's manifest may have for it to be read: pictures, date text, and commands that only set its frame
     * rate, how often it is drawn, or a hidden picture's animation (HyperOS 4's clock shows its second hand with them when
     * the launcher asks for it): [manifest] tells whether they are for a hidden one.
     */
    private val LIVE_TAGS = setOf("Icon", "Image", "Text", "ExternalCommands", "Trigger", "FrameRateCommand", "FolmeState", "FolmeConfig",
        "FolmeCommand", "Function", "FunctionCommand", "VariableCommand", "ExternCommand", "IfCommand", "Consequent")
    private val FOLME_COMMAND = Regex("<FolmeCommand\\b([^<>]*)>")
    private val TAG = Regex("<([A-Za-z][\\w.]*)")
    private val ELEMENT = Regex("<(Image|Text)\\b([^<>]*)>")
    private val ATTR = Regex("(?<![A-Za-z])([A-Za-z]+)\\s*=\\s*\"([^\"]*)\"")
    private val ICON = Regex("<Icon\\b([^<>]*)>")
    private val VARIABLE = Regex("<Variable\\s+name\\s*=\\s*\"(\\w{1,40})\"\\s+value\\s*=\\s*\"([^\"]{0,40})\"")
    private val LAYER = Regex("layer(\\d{1,2})")
    private val FOLDER = Regex("[A-Za-z0-9_]{1,40}")
    private val WEEKDAY = Regex("formatDate\\(\\s*'E{1,4}'\\s*,\\s*#time_sys\\s*\\)")
    private val DATE = Regex("formatDate\\(\\s*'d{1,2}'\\s*,\\s*#time_sys\\s*\\)")
    private val COLOR = Regex("#([0-9A-Fa-f]{6}|[0-9A-Fa-f]{8})")
    private const val MAX_LAYERS = 16

    /**
     * What [manifest] (in [folder] of the tree) draws, each picture's size from [size] (its path -> width and height,
     * null when missing): pictures as they are; hands turning about the canvas's centre at the hour's, minute's or
     * second's pace (at whatever time they show); the picture of the day ("<name>.png" with srcid="#date": "<name>_1.png"
     * to "_31.png"); the weekday's and the date's text, of which the colour is kept; a hidden picture (alpha 0) not at all.
     * Null for anything else: other elements (groups, variables, other text), pictures sized, faded or shown by an
     * animation, a hand turning about another point or at another pace.
     */
    private fun manifest(manifest: ByteArray, folder: String, size: (String) -> Pair<Int, Int>?): Drawn? {
        val text = without(without(String(manifest, Charsets.UTF_8), "<!--", "-->"), "<?", "?>")
        if (TAG.findAll(text).any { it.groupValues[1] !in LIVE_TAGS }) return null
        val icon = ICON.find(text)?.let { attrs(it.groupValues[1]) } ?: return null
        val w = icon["width"]?.let { eval(it) }?.toInt() ?: return null
        val h = icon["height"]?.let { eval(it) }?.toInt() ?: return null
        if (w !in LibraryZip.MIN_IMAGE_SIDE..LibraryZip.MAX_IMAGE_SIDE || h !in LibraryZip.MIN_IMAGE_SIDE..LibraryZip.MAX_IMAGE_SIDE) return null
        val parts = ArrayList<Placed>()
        val angles = HashMap<Role, Pair<Double, Double>>()
        var weekday: Int? = null
        var date: Int? = null
        val hidden = HashSet<String>()
        for (m in ELEMENT.findAll(text)) {
            val a = attrs(m.groupValues[2].removeSuffix("/"))
            if (m.groupValues[1] == "Text") {
                val exp = a["textExp"]?.trim() ?: return null
                val color = a["color"]?.trim()?.let { COLOR.matchEntire(it) }?.groupValues?.get(1)
                    ?.let { if (it.length == 6) (0xFF000000 or it.toLong(16)).toInt() else it.toLong(16).toInt() } ?: return null
                when {
                    WEEKDAY.matches(exp) && weekday == null -> weekday = color
                    DATE.matches(exp) && date == null -> date = color
                    else -> return null
                }
                continue
            }
            if (a.keys.any { it !in IMAGE_ATTRS } || parts.size >= MAX_PARTS) return null
            val alpha = a["alpha"]?.let { eval(it) ?: return null } ?: 255.0
            if (alpha == 0.0) {
                a["name"]?.let { hidden += it }
                continue
            }
            if (alpha != 255.0) return null
            if ((a["cornerRadius"]?.let { eval(it) } ?: 0.0) != 0.0) return null
            val src = a["src"]?.takeIf { s -> s.isNotEmpty() && '/' !in s && '\\' !in s && !s.startsWith(".") } ?: return null
            val srcid = a["srcid"]?.replace(" ", "")
            val days = when (srcid) {
                null -> emptyList()
                "#date" -> {
                    val stem = src.substringBeforeLast('.')
                    val ext = src.substringAfterLast('.', "png")
                    (1..31).map { "$folder${stem}_$it.$ext" }
                }
                else -> return null
            }
            val first = days.firstOrNull() ?: (folder + src)
            val (iw, ih) = size(first) ?: return null
            val x = eval(a["x"] ?: "0") ?: return null
            val y = eval(a["y"] ?: "0") ?: return null
            val dx = when (a["align"] ?: "left") { "left" -> 0.0; "center" -> 0.5; "right" -> 1.0; else -> return null }
            val dy = when (a["alignV"] ?: "top") { "top" -> 0.0; "center" -> 0.5; "bottom" -> 1.0; else -> return null }
            val left = x - dx * iw
            val top = y - dy * ih
            val rotation = a["rotation"]
            if (days.isNotEmpty()) {
                // (Each day's picture placed by its own size: as the manifest aligns it.)
                if (rotation != null || days.drop(1).any { size(it) == null }) return null
                parts += Placed(first, left, top, Role.DAY, days, x, y, dx, dy)
                continue
            }
            if (rotation == null || eval(rotation) == 0.0) {
                parts += Placed(first, left, top, Role.STILL)
                continue
            }
            // A hand: turned by the time at a hand's pace, about the canvas's centre.
            val zero = eval(rotation, TIME_ZERO) ?: return null
            fun per(v: String) = eval(rotation, TIME_ZERO + (v to 1.0))?.minus(zero)
            fun near(d: Double?, v: Double) = d != null && abs(d - v) < 1e-6
            val hour = per("hour12")
            val minute = per("minute")
            val second = per("second")
            val role = when {
                near(hour, 30.0) && (near(minute, 0.0) || near(minute, 0.5)) && (near(second, 0.0) || near(second, 0.5 / 60)) -> Role.HOUR
                near(hour, 0.0) && near(minute, 6.0) && (near(second, 0.0) || near(second, 0.1)) -> Role.MINUTE
                near(hour, 0.0) && near(minute, 0.0) && near(second, 6.0) -> Role.SECOND
                else -> return null
            }
            if (per("hour24")?.let { near(it, 0.0) } != true || per("msec")?.let { abs(it) < 0.01 } != true) return null
            val px = eval(a["pivotX"] ?: return null) ?: return null
            val py = eval(a["pivotY"] ?: return null) ?: return null
            if (abs(left + px - w / 2.0) > 1.5 || abs(top + py - h / 2.0) > 1.5) return null
            if (angles.put(role, zero to (minute ?: 0.0)) != null) return null
            parts += Placed(first, left, top, role)
        }
        if (FOLME_COMMAND.findAll(text).any { attrs(it.groupValues[1])["target"] !in hidden }) return null
        return Drawn(w, h, parts, angles, weekday, date)
    }

    /** [text] without what is between [start] and [end], both gone with it (its comments). (No regex: with many unclosed ones it would take minutes.) */
    private fun without(text: String, start: String, end: String): String {
        val out = StringBuilder(text.length)
        var at = 0
        while (true) {
            val i = text.indexOf(start, at)
            val e = if (i < 0) -1 else text.indexOf(end, i + start.length)
            if (e < 0) return out.append(text, at, text.length).toString()
            out.append(text, at, i)
            at = e + end.length
        }
    }

    /** Most pictures of a live icon, and of one of its manifests, that are drawn. */
    private const val MAX_PARTS = 32

    private val IMAGE_ATTRS = setOf("src", "srcid", "x", "y", "align", "alignV", "pivotX", "pivotY", "rotation", "name", "cornerRadius", "alpha")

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

// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import java.io.ByteArrayInputStream
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan
import org.w3c.dom.Element
import org.w3c.dom.Node

/**
 * A vector picture a user picked for an icon (SVG, or an Android vector drawable's XML source), read into shapes in the
 * order they are drawn on a [width] × [height] canvas (VectorRender draws them). Only what icons use is read: paths
 * and basic shapes, groups, `<use>`, transforms, solid and gradient fills and strokes, opacity, clip paths and simple
 * CSS (type, class and id selectors). Text, embedded pictures, masks, filters and patterns are left out.
 *
 * The XML is read without any DTD (refused when it declares entities) and nothing outside the file is loaded.
 */
class VectorArt(val width: Float, val height: Float, val shapes: List<Shape>) {
    /** An affine transform as SVG writes it: x' = a·x + c·y + e, y' = b·x + d·y + f. */
    data class Affine(val a: Float, val b: Float, val c: Float, val d: Float, val e: Float, val f: Float) {
        /** This transform after [o] (o applied first). */
        operator fun times(o: Affine) = Affine(
            a * o.a + c * o.b, b * o.a + d * o.b,
            a * o.c + c * o.d, b * o.c + d * o.d,
            a * o.e + c * o.f + e, b * o.e + d * o.f + f,
        )

        companion object {
            val IDENTITY = Affine(1f, 0f, 0f, 1f, 0f, 0f)
            fun translate(x: Float, y: Float) = Affine(1f, 0f, 0f, 1f, x, y)
            fun scale(x: Float, y: Float) = Affine(x, 0f, 0f, y, 0f, 0f)
            fun rotate(degrees: Float): Affine {
                val r = degrees * PI.toFloat() / 180f
                return Affine(cos(r), sin(r), -sin(r), cos(r), 0f, 0f)
            }
        }
    }

    data class Stop(val offset: Float, val argb: Int)

    /** How a shape is filled or stroked; gradient coordinates are in [userSpace] or in the shape's bounds (0..1). */
    sealed interface Paint {
        data class Solid(val argb: Int) : Paint
        data class Linear(val x1: Float, val y1: Float, val x2: Float, val y2: Float, val stops: List<Stop>, val userSpace: Boolean,
            val transform: Affine, val spread: Spread) : Paint
        data class Radial(val cx: Float, val cy: Float, val r: Float, val stops: List<Stop>, val userSpace: Boolean,
            val transform: Affine, val spread: Spread) : Paint
        data class Sweep(val cx: Float, val cy: Float, val stops: List<Stop>) : Paint
    }

    enum class Spread { PAD, REFLECT, REPEAT }
    enum class Cap { BUTT, ROUND, SQUARE }
    enum class Join { MITER, ROUND, BEVEL }

    /** A clip: the union of its parts, each path data in the canvas's coordinates by [ClipPart.transform]. */
    data class ClipPart(val path: String, val transform: Affine, val evenOdd: Boolean)

    data class Shape(
        /** SVG path data (the syntax of Android's pathData too). */
        val path: String,
        val transform: Affine,
        val fill: Paint?,
        val evenOdd: Boolean,
        val stroke: Paint?,
        val strokeWidth: Float,
        val cap: Cap,
        val join: Join,
        val miter: Float,
        /** Clips that all apply (each a union of parts). */
        val clips: List<List<ClipPart>>,
    )

    companion object {
        /** Elements read at most (a file can nest thousands of `<use>`s). */
        private const val MAX_SHAPES = 20_000
        private const val MAX_DEPTH = 64
        private const val ANDROID = "http://schemas.android.com/apk/res/android"
        private const val XLINK = "http://www.w3.org/1999/xlink"

        /** Whether [bytes] look like XML (after a byte order mark and white space): only then is [read] worth trying. */
        fun looksLikeXml(bytes: ByteArray): Boolean {
            val text = decode(bytes.copyOfRange(0, minOf(bytes.size, 512))) ?: return false
            return text.trimStart().startsWith("<")
        }

        /** The picture in [bytes] (an SVG or an Android vector drawable's XML), or null if it is neither or has nothing to draw. */
        fun read(bytes: ByteArray): VectorArt? = runCatching {
            val text = decode(bytes) ?: return null
            val root = parse(text) ?: return null
            when (root.localName ?: root.tagName) {
                "svg" -> Svg(root).read()
                "vector" -> readVector(root)
                else -> null
            }
        }.getOrNull()?.takeIf { it.shapes.isNotEmpty() && it.width > 0f && it.height > 0f }

        /** UTF-8 (or UTF-16 with its byte order mark), without the mark. */
        private fun decode(bytes: ByteArray): String? = when {
            bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte() -> String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
            bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte() -> String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)
            bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte() -> String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
            else -> String(bytes, Charsets.UTF_8)
        }

        private val DOCTYPE = Regex("<!DOCTYPE[^>\\[]*(\\[[^\\]]*])?\\s*>", RegexOption.IGNORE_CASE)

        /**
         * The document's root, parsed with nothing loaded from outside: a DOCTYPE (editors write one pointing at the
         * SVG 1.1 DTD) is dropped, one declaring entities refuses the file.
         */
        private fun parse(text: String): Element? {
            if (text.contains("<!ENTITY", ignoreCase = true)) return null
            val clean = DOCTYPE.replace(text, "")
            if (clean.contains("<!DOCTYPE", ignoreCase = true)) return null
            val factory = DocumentBuilderFactory.newInstance()
            factory.isNamespaceAware = true
            factory.isExpandEntityReferences = false
            factory.isValidating = false
            // (Each where the parser knows it: Android's and the JDK's know different ones.)
            fun feature(name: String, on: Boolean) {
                try {
                    factory.setFeature(name, on)
                } catch (_: Exception) {
                }
            }
            feature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
            feature("http://apache.org/xml/features/disallow-doctype-decl", true)
            feature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false)
            feature("http://xml.org/sax/features/external-general-entities", false)
            feature("http://xml.org/sax/features/external-parameter-entities", false)
            val builder = factory.newDocumentBuilder()
            builder.setEntityResolver { _, _ -> org.xml.sax.InputSource(java.io.StringReader("")) }
            builder.setErrorHandler(null)
            return builder.parse(ByteArrayInputStream(clean.toByteArray(Charsets.UTF_8))).documentElement
        }

        internal fun Element.children(): List<Element> {
            val out = ArrayList<Element>()
            var n: Node? = firstChild
            while (n != null) {
                if (n is Element) out += n
                n = n.nextSibling
            }
            return out
        }

        internal fun Element.name(): String = localName ?: tagName.substringAfter(':')

        // ---- numbers and colours ----

        private val NUMBER = Regex("[-+]?(?:\\d+\\.?\\d*|\\.\\d+)(?:[eE][-+]?\\d+)?")

        fun numbers(s: String?): List<Float> = if (s == null) emptyList() else NUMBER.findAll(s).mapNotNull { it.value.toFloatOrNull() }.toList()

        /** A length: its number (units other than %, which [percentOf] resolves, read as user units). */
        internal fun length(s: String?, percentOf: Float = 0f): Float? {
            val t = s?.trim() ?: return null
            val n = NUMBER.find(t)?.value?.toFloatOrNull() ?: return null
            return if (t.endsWith("%")) n / 100f * percentOf else n
        }

        /** The colour names of CSS (each before its RRGGBB). */
        private val NAMED: Map<String, Int> = (
            "aliceblue f0f8ff antiquewhite faebd7 aqua 00ffff aquamarine 7fffd4 azure f0ffff beige f5f5dc bisque ffe4c4 black " +
                "000000 blanchedalmond ffebcd blue 0000ff blueviolet 8a2be2 brown a52a2a burlywood deb887 cadetblue 5f9ea0 chartreuse " +
                "7fff00 chocolate d2691e coral ff7f50 cornflowerblue 6495ed cornsilk fff8dc crimson dc143c cyan 00ffff darkblue 00008b " +
                "darkcyan 008b8b darkgoldenrod b8860b darkgray a9a9a9 darkgreen 006400 darkgrey a9a9a9 darkkhaki bdb76b darkmagenta " +
                "8b008b darkolivegreen 556b2f darkorange ff8c00 darkorchid 9932cc darkred 8b0000 darksalmon e9967a darkseagreen 8fbc8f " +
                "darkslateblue 483d8b darkslategray 2f4f4f darkslategrey 2f4f4f darkturquoise 00ced1 darkviolet 9400d3 deeppink ff1493 " +
                "deepskyblue 00bfff dimgray 696969 dimgrey 696969 dodgerblue 1e90ff firebrick b22222 floralwhite fffaf0 forestgreen " +
                "228b22 fuchsia ff00ff gainsboro dcdcdc ghostwhite f8f8ff gold ffd700 goldenrod daa520 gray 808080 green 008000 " +
                "greenyellow adff2f grey 808080 honeydew f0fff0 hotpink ff69b4 indianred cd5c5c indigo 4b0082 ivory fffff0 khaki f0e68c " +
                "lavender e6e6fa lavenderblush fff0f5 lawngreen 7cfc00 lemonchiffon fffacd lightblue add8e6 lightcoral f08080 lightcyan " +
                "e0ffff lightgoldenrodyellow fafad2 lightgray d3d3d3 lightgreen 90ee90 lightgrey d3d3d3 lightpink ffb6c1 lightsalmon " +
                "ffa07a lightseagreen 20b2aa lightskyblue 87cefa lightslategray 778899 lightslategrey 778899 lightsteelblue b0c4de " +
                "lightyellow ffffe0 lime 00ff00 limegreen 32cd32 linen faf0e6 magenta ff00ff maroon 800000 mediumaquamarine 66cdaa " +
                "mediumblue 0000cd mediumorchid ba55d3 mediumpurple 9370db mediumseagreen 3cb371 mediumslateblue 7b68ee " +
                "mediumspringgreen 00fa9a mediumturquoise 48d1cc mediumvioletred c71585 midnightblue 191970 mintcream f5fffa mistyrose " +
                "ffe4e1 moccasin ffe4b5 navajowhite ffdead navy 000080 oldlace fdf5e6 olive 808000 olivedrab 6b8e23 orange ffa500 " +
                "orangered ff4500 orchid da70d6 palegoldenrod eee8aa palegreen 98fb98 paleturquoise afeeee palevioletred db7093 " +
                "papayawhip ffefd5 peachpuff ffdab9 peru cd853f pink ffc0cb plum dda0dd powderblue b0e0e6 purple 800080 rebeccapurple " +
                "663399 red ff0000 rosybrown bc8f8f royalblue 4169e1 saddlebrown 8b4513 salmon fa8072 sandybrown f4a460 seagreen 2e8b57 " +
                "seashell fff5ee sienna a0522d silver c0c0c0 skyblue 87ceeb slateblue 6a5acd slategray 708090 slategrey 708090 snow " +
                "fffafa springgreen 00ff7f steelblue 4682b4 tan d2b48c teal 008080 thistle d8bfd8 tomato ff6347 turquoise 40e0d0 violet " +
                "ee82ee wheat f5deb3 white ffffff whitesmoke f5f5f5 yellow ffff00 yellowgreen 9acd32"
            ).split(' ').chunked(2).associate { (name, rgb) -> name to (0xFF shl 24 or rgb.toInt(16)) } + ("transparent" to 0)

        private fun hex(h: String, androidOrder: Boolean): Int? {
            val v = h.toLongOrNull(16) ?: return null
            fun dup(x: Long) = x * 17
            return when (h.length) {
                3 -> (0xFF000000 or (dup(v shr 8 and 0xF) shl 16) or (dup(v shr 4 and 0xF) shl 8) or dup(v and 0xF)).toInt()
                4 -> if (androidOrder) (dup(v shr 12 and 0xF) shl 24 or (dup(v shr 8 and 0xF) shl 16) or (dup(v shr 4 and 0xF) shl 8) or dup(v and 0xF)).toInt()
                else (dup(v and 0xF) shl 24 or (dup(v shr 12 and 0xF) shl 16) or (dup(v shr 8 and 0xF) shl 8) or dup(v shr 4 and 0xF)).toInt()
                6 -> (0xFF000000 or v).toInt()
                8 -> if (androidOrder) v.toInt() else ((v and 0xFF) shl 24 or (v shr 8)).toInt()
                else -> null
            }
        }

        /** A CSS colour (hex, rgb()/rgba(), hsl()/hsla(), a name), or null. */
        fun cssColor(s: String, current: Int = 0xFF000000.toInt()): Int? {
            val t = s.trim().lowercase()
            if (t == "currentcolor") return current
            if (t.startsWith("#")) return hex(t.substring(1), androidOrder = false)
            NAMED[t]?.let { return it }
            val fn = t.substringBefore('(').trim()
            if (fn != t && t.endsWith(")")) {
                val parts = t.substringAfter('(').dropLast(1).split(',', ' ', '/').map { it.trim() }.filter { it.isNotEmpty() }
                if (parts.size < 3) return null
                fun channel(p: String) = (if (p.endsWith("%")) (p.dropLast(1).toFloatOrNull() ?: 0f) * 2.55f else p.toFloatOrNull() ?: 0f).coerceIn(0f, 255f)
                fun alpha(p: String?) = if (p == null) 1f else (if (p.endsWith("%")) (p.dropLast(1).toFloatOrNull() ?: 100f) / 100f else p.toFloatOrNull() ?: 1f).coerceIn(0f, 1f)
                val a = alpha(parts.getOrNull(3))
                val (r, g, b) = when (fn) {
                    "rgb", "rgba" -> Triple(channel(parts[0]), channel(parts[1]), channel(parts[2]))
                    "hsl", "hsla" -> hsl(parts[0].removeSuffix("deg").toFloatOrNull() ?: 0f,
                        (parts[1].removeSuffix("%").toFloatOrNull() ?: 0f) / 100f, (parts[2].removeSuffix("%").toFloatOrNull() ?: 0f) / 100f)
                    else -> return null
                }
                return (Math.round(a * 255) shl 24) or (Math.round(r) shl 16) or (Math.round(g) shl 8) or Math.round(b)
            }
            return null
        }

        private fun hsl(h: Float, s: Float, l: Float): Triple<Float, Float, Float> {
            val c = (1 - kotlin.math.abs(2 * l - 1)) * s
            val hh = ((h % 360f) + 360f) % 360f / 60f
            val x = c * (1 - kotlin.math.abs(hh % 2 - 1))
            val (r, g, b) = when {
                hh < 1 -> Triple(c, x, 0f)
                hh < 2 -> Triple(x, c, 0f)
                hh < 3 -> Triple(0f, c, x)
                hh < 4 -> Triple(0f, x, c)
                hh < 5 -> Triple(x, 0f, c)
                else -> Triple(c, 0f, x)
            }
            val m = l - c / 2
            return Triple((r + m) * 255, (g + m) * 255, (b + m) * 255)
        }

        /** [argb] with its alpha multiplied by [k]. */
        fun withAlpha(argb: Int, k: Float): Int {
            val a = Math.round((argb ushr 24) * k.coerceIn(0f, 1f))
            return (a shl 24) or (argb and 0xFFFFFF)
        }

        internal fun Paint.withAlpha(k: Float): Paint = if (k >= 1f) this else when (this) {
            is Paint.Solid -> Paint.Solid(withAlpha(argb, k))
            is Paint.Linear -> copy(stops = stops.map { it.copy(argb = withAlpha(it.argb, k)) })
            is Paint.Radial -> copy(stops = stops.map { it.copy(argb = withAlpha(it.argb, k)) })
            is Paint.Sweep -> copy(stops = stops.map { it.copy(argb = withAlpha(it.argb, k)) })
        }

        /** An SVG transform list. */
        fun transform(s: String?): Affine {
            if (s.isNullOrBlank()) return Affine.IDENTITY
            var m = Affine.IDENTITY
            for (match in Regex("(matrix|translate|scale|rotate|skewX|skewY)\\s*\\(([^)]*)\\)").findAll(s)) {
                val n = numbers(match.groupValues[2])
                val t = when (match.groupValues[1]) {
                    "matrix" -> if (n.size >= 6) Affine(n[0], n[1], n[2], n[3], n[4], n[5]) else Affine.IDENTITY
                    "translate" -> Affine.translate(n.getOrElse(0) { 0f }, n.getOrElse(1) { 0f })
                    "scale" -> Affine.scale(n.getOrElse(0) { 1f }, n.getOrElse(1) { n.getOrElse(0) { 1f } })
                    "rotate" -> if (n.size >= 3) Affine.translate(n[1], n[2]) * Affine.rotate(n[0]) * Affine.translate(-n[1], -n[2])
                    else Affine.rotate(n.getOrElse(0) { 0f })
                    "skewX" -> Affine(1f, 0f, tan(n.getOrElse(0) { 0f } * PI.toFloat() / 180f), 1f, 0f, 0f)
                    else -> Affine(1f, tan(n.getOrElse(0) { 0f } * PI.toFloat() / 180f), 0f, 1f, 0f, 0f)
                }
                m *= t
            }
            return m
        }

        /**
         * Path data [d] with each arc's two flags apart from what follows them: SVG lets them run together
         * ("a2 2 0 00-2 2"), as optimisers write them, and Android's parser reads that as one number. An arc that can't be
         * read stays as it is.
         */
        fun arcFlags(d: String): String {
            if (d.none { it == 'a' || it == 'A' }) return d
            val out = StringBuilder(d.length + 16)
            var i = 0
            while (i < d.length) {
                val c = d[i++]
                out.append(c)
                if (c != 'a' && c != 'A') continue
                var end = i
                while (end < d.length && (!d[end].isLetter() || d[end] == 'e' || d[end] == 'E')) end++
                val arguments = d.substring(i, end)
                out.append(arcs(arguments) ?: arguments)
                i = end
            }
            return out.toString()
        }

        /** The arguments [s] of an arc command (seven an arc, any number of arcs) with a space after each; null if they aren't. */
        private fun arcs(s: String): String? {
            val out = StringBuilder(s.length + 16)
            var at = 0
            var n = 0
            while (true) {
                while (at < s.length && (s[at].isWhitespace() || s[at] == ',')) at++
                if (at == s.length) return if (n % 7 == 0) out.toString() else null
                // (The fourth and fifth are flags: one character, 0 or 1.)
                val argument = if (n % 7 == 3 || n % 7 == 4) s.substring(at, at + 1).takeIf { it == "0" || it == "1" }
                else NUMBER.matchAt(s, at)?.value
                out.append(argument ?: return null).append(' ')
                at += argument.length
                n++
            }
        }

        internal fun f(x: Float): String = if (x == x.toLong().toFloat()) x.toLong().toString() else x.toString()

        fun rectPath(x: Float, y: Float, w: Float, h: Float, rx0: Float?, ry0: Float?): String? {
            if (w <= 0f || h <= 0f) return null
            val rx = (rx0 ?: ry0 ?: 0f).coerceIn(0f, w / 2)
            val ry = (ry0 ?: rx0 ?: 0f).coerceIn(0f, h / 2)
            if (rx == 0f || ry == 0f) return "M${f(x)} ${f(y)}H${f(x + w)}V${f(y + h)}H${f(x)}Z"
            return "M${f(x + rx)} ${f(y)}H${f(x + w - rx)}A${f(rx)} ${f(ry)} 0 0 1 ${f(x + w)} ${f(y + ry)}V${f(y + h - ry)}" +
                "A${f(rx)} ${f(ry)} 0 0 1 ${f(x + w - rx)} ${f(y + h)}H${f(x + rx)}A${f(rx)} ${f(ry)} 0 0 1 ${f(x)} ${f(y + h - ry)}" +
                "V${f(y + ry)}A${f(rx)} ${f(ry)} 0 0 1 ${f(x + rx)} ${f(y)}Z"
        }

        fun ellipsePath(cx: Float, cy: Float, rx: Float, ry: Float): String? {
            if (rx <= 0f || ry <= 0f) return null
            return "M${f(cx - rx)} ${f(cy)}A${f(rx)} ${f(ry)} 0 1 0 ${f(cx + rx)} ${f(cy)}A${f(rx)} ${f(ry)} 0 1 0 ${f(cx - rx)} ${f(cy)}Z"
        }

        internal fun polyPath(points: String?, close: Boolean): String? {
            val n = numbers(points)
            if (n.size < 4) return null
            val sb = StringBuilder("M${f(n[0])} ${f(n[1])}")
            var i = 2
            while (i + 1 < n.size) {
                sb.append("L${f(n[i])} ${f(n[i + 1])}")
                i += 2
            }
            if (close) sb.append('Z')
            return sb.toString()
        }

        // ---- Android vector drawables ----

        private fun Element.a(name: String): String? = getAttributeNS(ANDROID, name).takeIf { it.isNotEmpty() }

        /** An Android colour: #RGB, #ARGB, #RRGGBB, #AARRGGBB, or the framework's white, black and transparent. */
        private fun androidColor(s: String?): Int? {
            val t = s?.trim() ?: return null
            return when {
                t.startsWith("#") -> hex(t.substring(1), androidOrder = true)
                t == "@android:color/white" -> 0xFFFFFFFF.toInt()
                t == "@android:color/black" -> 0xFF000000.toInt()
                t == "@android:color/transparent" -> 0
                // (A theme attribute or app colour the file can't tell: drawn in black, as icons are tinted anyway.)
                t.startsWith("?") || t.startsWith("@") -> 0xFF000000.toInt()
                else -> null
            }
        }

        private fun readVector(root: Element): VectorArt? {
            val w = root.a("viewportWidth")?.toFloatOrNull() ?: return null
            val h = root.a("viewportHeight")?.toFloatOrNull() ?: return null
            val alpha = root.a("alpha")?.toFloatOrNull() ?: 1f
            val shapes = ArrayList<Shape>()
            fun walk(e: Element, m: Affine, clips: List<List<ClipPart>>, depth: Int) {
                if (depth > MAX_DEPTH) return
                var active = clips
                for (c in e.children()) {
                    if (shapes.size >= MAX_SHAPES) return
                    when (c.name()) {
                        "group" -> {
                            val px = c.a("pivotX")?.toFloatOrNull() ?: 0f
                            val py = c.a("pivotY")?.toFloatOrNull() ?: 0f
                            val g = Affine.translate((c.a("translateX")?.toFloatOrNull() ?: 0f) + px, (c.a("translateY")?.toFloatOrNull() ?: 0f) + py) *
                                Affine.rotate(c.a("rotation")?.toFloatOrNull() ?: 0f) *
                                Affine.scale(c.a("scaleX")?.toFloatOrNull() ?: 1f, c.a("scaleY")?.toFloatOrNull() ?: 1f) *
                                Affine.translate(-px, -py)
                            walk(c, m * g, active, depth + 1)
                        }
                        // (A clip path clips what comes after it in its group.)
                        "clip-path" -> c.a("pathData")?.let { active = active + listOf(listOf(ClipPart(it, m, false))) }
                        "path" -> {
                            val data = c.a("pathData") ?: continue
                            val fill = vectorPaint(c, "fillColor")?.withAlpha((c.a("fillAlpha")?.toFloatOrNull() ?: 1f) * alpha)
                            val stroke = vectorPaint(c, "strokeColor")?.withAlpha((c.a("strokeAlpha")?.toFloatOrNull() ?: 1f) * alpha)
                            val width = c.a("strokeWidth")?.toFloatOrNull() ?: 0f
                            shapes += Shape(
                                data, m, fill, c.a("fillType") == "evenOdd", stroke.takeIf { width > 0f }, width,
                                when (c.a("strokeLineCap")) { "round" -> Cap.ROUND; "square" -> Cap.SQUARE; else -> Cap.BUTT },
                                when (c.a("strokeLineJoin")) { "round" -> Join.ROUND; "bevel" -> Join.BEVEL; else -> Join.MITER },
                                c.a("strokeMiterLimit")?.toFloatOrNull() ?: 4f, active,
                            )
                        }
                    }
                }
            }
            walk(root, Affine.IDENTITY, emptyList(), 0)
            // A tint (src_in, the default and what icons use) paints every shape in its colour, keeping their alpha.
            val tint = androidColor(root.a("tint")) ?: return VectorArt(w, h, shapes)
            fun tinted(p: Paint?): Paint? = when (p) {
                null -> null
                is Paint.Solid -> Paint.Solid(tintStop(tint, p.argb))
                is Paint.Linear -> p.copy(stops = p.stops.map { it.copy(argb = tintStop(tint, it.argb)) })
                is Paint.Radial -> p.copy(stops = p.stops.map { it.copy(argb = tintStop(tint, it.argb)) })
                is Paint.Sweep -> p.copy(stops = p.stops.map { it.copy(argb = tintStop(tint, it.argb)) })
            }
            return VectorArt(w, h, shapes.map { it.copy(fill = tinted(it.fill), stroke = tinted(it.stroke)) })
        }

        private fun tintStop(tint: Int, argb: Int) = withAlpha(tint or (0xFF shl 24), (argb ushr 24) / 255f * (tint ushr 24) / 255f)

        /** A path's colour attribute, or the gradient given for it in an `<aapt:attr>` child. */
        private fun vectorPaint(path: Element, attr: String): Paint? {
            for (c in path.children()) {
                if (c.name() != "attr" || c.getAttribute("name").substringAfter(':') != attr) continue
                val g = c.children().firstOrNull { it.name() == "gradient" } ?: continue
                val items = g.children().filter { it.name() == "item" }.mapNotNull { i ->
                    val o = i.a("offset")?.toFloatOrNull() ?: return@mapNotNull null
                    Stop(o.coerceIn(0f, 1f), androidColor(i.a("color")) ?: return@mapNotNull null)
                }
                val stops = items.ifEmpty {
                    listOfNotNull(
                        androidColor(g.a("startColor"))?.let { Stop(0f, it) },
                        androidColor(g.a("centerColor"))?.let { Stop(0.5f, it) },
                        androidColor(g.a("endColor"))?.let { Stop(1f, it) },
                    )
                }
                if (stops.isEmpty()) return null
                val spread = when (g.a("tileMode")) { "mirror" -> Spread.REFLECT; "repeat" -> Spread.REPEAT; else -> Spread.PAD }
                fun n(name: String) = g.a(name)?.toFloatOrNull() ?: 0f
                return when (g.a("type")) {
                    "radial" -> Paint.Radial(n("centerX"), n("centerY"), n("gradientRadius"), stops, true, Affine.IDENTITY, spread)
                    "sweep" -> Paint.Sweep(n("centerX"), n("centerY"), stops)
                    else -> Paint.Linear(n("startX"), n("startY"), n("endX"), n("endY"), stops, true, Affine.IDENTITY, spread)
                }
            }
            return androidColor(path.a(attr))?.takeIf { it ushr 24 != 0 }?.let { Paint.Solid(it) }
        }
    }

    /** One SVG document's reading: its ids, its style sheet and the shapes it draws. */
    private class Svg(private val root: Element) {
        private val ids = HashMap<String, Element>()
        private val rules = ArrayList<Rule>()
        private val shapes = ArrayList<Shape>()
        private var width = 0f
        private var height = 0f

        private class Rule(val selector: Selector, val specificity: Int, val order: Int, val declarations: Map<String, String>)
        private class Selector(val type: String?, val id: String?, val classes: List<String>)

        /** Inherited properties as they stand at an element (with the ones that aren't inherited, for that element only). */
        private data class Style(
            val fill: String = "black", val fillOpacity: Float = 1f, val fillRule: String = "nonzero",
            val stroke: String = "none", val strokeOpacity: Float = 1f, val strokeWidth: String = "1",
            val cap: String = "butt", val join: String = "miter", val miter: Float = 4f,
            val color: String = "black", val visible: Boolean = true, val clipRule: String = "nonzero",
        )

        fun read(): VectorArt? {
            collect(root, 0)
            val box = numbers(root.getAttribute("viewBox"))
            val base: Affine
            if (box.size >= 4 && box[2] > 0f && box[3] > 0f) {
                width = box[2]
                height = box[3]
                base = Affine.translate(-box[0], -box[1])
            } else {
                width = length(root.getAttribute("width").ifEmpty { null }) ?: return null
                height = length(root.getAttribute("height").ifEmpty { null }) ?: return null
                base = Affine.IDENTITY
            }
            walk(root, base, Style(), 1f, emptyList(), 0, root = true)
            return VectorArt(width, height, shapes)
        }

        private fun collect(e: Element, depth: Int) {
            if (depth > MAX_DEPTH) return
            e.getAttribute("id").takeIf { it.isNotEmpty() }?.let { ids.putIfAbsent(it, e) }
            if (e.name() == "style") parseCss(e.textContent.orEmpty())
            for (c in e.children()) collect(c, depth + 1)
        }

        private fun parseCss(css: String) {
            val text = css.replace(Regex("/\\*[\\s\\S]*?\\*/"), "")
            for (block in text.split('}')) {
                val selectors = block.substringBefore('{', "").trim()
                val body = block.substringAfter('{', "")
                if (selectors.isEmpty() || selectors.startsWith("@")) continue
                val decls = declarations(body)
                for (raw in selectors.split(',')) {
                    val s = raw.trim()
                    // (Simple selectors only: a type, an id and classes, nothing that combines elements.)
                    if (!Regex("^[A-Za-z_*][-\\w]*|^(?:[A-Za-z_][-\\w]*)?(?:[.#][-\\w]+)+$").matches(s) || s.contains(' ')) continue
                    val type = Regex("^[A-Za-z_][-\\w]*").find(s)?.value
                    val id = Regex("#([-\\w]+)").find(s)?.groupValues?.get(1)
                    val classes = Regex("\\.([-\\w]+)").findAll(s).map { it.groupValues[1] }.toList()
                    val spec = (if (id != null) 100 else 0) + classes.size * 10 + (if (type != null) 1 else 0)
                    rules += Rule(Selector(type, id, classes), spec, rules.size, decls)
                }
            }
            rules.sortWith(compareBy<Rule> { it.specificity }.thenBy { it.order })
        }

        private fun declarations(body: String): Map<String, String> = body.split(';').mapNotNull { d ->
            val k = d.substringBefore(':', "").trim().lowercase()
            val v = d.substringAfter(':', "").replace("!important", "").trim()
            if (k.isEmpty() || v.isEmpty()) null else k to v
        }.toMap()

        /** The element's own properties: presentation attributes, then matching CSS rules, then its style attribute. */
        private fun props(e: Element): Map<String, String> {
            val out = HashMap<String, String>()
            for (p in PROPERTIES) e.getAttribute(p).takeIf { it.isNotEmpty() }?.let { out[p] = it.trim() }
            val classes = e.getAttribute("class").split(' ', '\t', '\n').filter { it.isNotEmpty() }
            val id = e.getAttribute("id")
            for (r in rules) {
                val s = r.selector
                if (s.type != null && s.type != "*" && s.type != e.name()) continue
                if (s.id != null && s.id != id) continue
                if (!classes.containsAll(s.classes)) continue
                out.putAll(r.declarations)
            }
            out.putAll(declarations(e.getAttribute("style")))
            // (The parent's value, or none for what isn't inherited: as without the property.)
            out.values.removeAll { it == "inherit" || it == "unset" }
            return out
        }

        private fun walk(e: Element, m: Affine, parent: Style, opacity: Float, clips: List<List<ClipPart>>, depth: Int, root: Boolean = false) {
            if (depth > MAX_DEPTH || shapes.size >= MAX_SHAPES) return
            val p = props(e)
            if (p["display"] == "none") return
            val style = inherit(parent, p)
            val alpha = opacity * (p["opacity"]?.let(::fraction) ?: 1f)
            val here = if (root) m else m * transform(e.getAttribute("transform"))
            val clip = p["clip-path"]?.let { clipOf(it, here, depth) }
            val allClips = if (clip == null) clips else clips + listOf(clip)
            when (val name = e.name()) {
                "svg", "g", "a", "switch" -> {
                    val inner = if (name == "svg" && !root) here * Affine.translate(length(e.getAttribute("x")) ?: 0f, length(e.getAttribute("y")) ?: 0f)
                    else here
                    for (c in e.children()) walk(c, inner, style, alpha, allClips, depth + 1)
                }
                "use" -> {
                    val target = ref(e.getAttributeNS(XLINK, "href").ifEmpty { e.getAttribute("href") }) ?: return
                    if (isAncestor(target, e)) return
                    val at = here * Affine.translate(length(e.getAttribute("x")) ?: 0f, length(e.getAttribute("y")) ?: 0f)
                    if (target.name() == "symbol") {
                        for (c in target.children()) walk(c, at, inherit(style, props(target)), alpha, allClips, depth + 1)
                    } else walk(target, at, style, alpha, allClips, depth + 1)
                }
                else -> {
                    val path = shapePath(e) ?: return
                    if (!style.visible) return
                    val fill = paint(style.fill, style)?.withAlpha(style.fillOpacity * alpha)
                    val strokeWidth = length(style.strokeWidth, diagonal()) ?: 1f
                    val stroke = if (strokeWidth > 0f) paint(style.stroke, style)?.withAlpha(style.strokeOpacity * alpha) else null
                    if (fill == null && stroke == null) return
                    shapes += Shape(
                        path, here, fill, style.fillRule == "evenodd", stroke, strokeWidth,
                        when (style.cap) { "round" -> Cap.ROUND; "square" -> Cap.SQUARE; else -> Cap.BUTT },
                        when (style.join) { "round" -> Join.ROUND; "bevel" -> Join.BEVEL; else -> Join.MITER },
                        style.miter, allClips,
                    )
                }
            }
        }

        private fun isAncestor(a: Element, of: Element): Boolean {
            var n: Node? = of
            while (n != null) {
                if (n === a) return true
                n = n.parentNode
            }
            return false
        }

        /** A fill or stroke that can be read, else null: a browser leaves out a value it doesn't know, so the parent's applies. */
        private fun paintValue(v: String?): String? =
            v?.takeIf { it.equals("none", ignoreCase = true) || it.startsWith("url(") || cssColor(it) != null }

        private fun diagonal() = sqrt((width * width + height * height) / 2f)

        private fun inherit(parent: Style, p: Map<String, String>): Style = parent.copy(
            fill = paintValue(p["fill"]) ?: parent.fill,
            fillOpacity = p["fill-opacity"]?.let(::fraction) ?: parent.fillOpacity,
            fillRule = p["fill-rule"] ?: parent.fillRule,
            stroke = paintValue(p["stroke"]) ?: parent.stroke,
            strokeOpacity = p["stroke-opacity"]?.let(::fraction) ?: parent.strokeOpacity,
            strokeWidth = p["stroke-width"] ?: parent.strokeWidth,
            cap = p["stroke-linecap"] ?: parent.cap,
            join = p["stroke-linejoin"] ?: parent.join,
            miter = p["stroke-miterlimit"]?.toFloatOrNull() ?: parent.miter,
            color = p["color"]?.takeIf { cssColor(it) != null && !it.equals("currentcolor", ignoreCase = true) } ?: parent.color,
            visible = p["visibility"]?.let { it == "visible" } ?: parent.visible,
            clipRule = p["clip-rule"] ?: parent.clipRule,
        )

        private fun fraction(s: String): Float? {
            val t = s.trim()
            val n = t.removeSuffix("%").toFloatOrNull() ?: return null
            return (if (t.endsWith("%")) n / 100f else n).coerceIn(0f, 1f)
        }

        private fun ref(s: String?): Element? {
            val t = s?.trim() ?: return null
            if (!t.startsWith("#")) return null
            return ids[t.substring(1)]
        }

        private fun urlRef(s: String): Element? = Regex("url\\(\\s*['\"]?#([^'\")\\s]+)['\"]?\\s*\\)").find(s)?.groupValues?.get(1)?.let { ids[it] }

        private fun shapePath(e: Element): String? {
            val w = width
            val h = height
            fun len(name: String, of: Float) = length(e.getAttribute(name).ifEmpty { null }, of)
            return when (e.name()) {
                "path" -> e.getAttribute("d").takeIf { it.isNotBlank() }
                "rect" -> rectPath(len("x", w) ?: 0f, len("y", h) ?: 0f, len("width", w) ?: 0f, len("height", h) ?: 0f,
                    len("rx", w)?.takeIf { e.getAttribute("rx") != "auto" }, len("ry", h)?.takeIf { e.getAttribute("ry") != "auto" })
                "circle" -> len("r", diagonal())?.let { r -> ellipsePath(len("cx", w) ?: 0f, len("cy", h) ?: 0f, r, r) }
                "ellipse" -> ellipsePath(len("cx", w) ?: 0f, len("cy", h) ?: 0f, len("rx", w) ?: 0f, len("ry", h) ?: 0f)
                "line" -> "M${f(len("x1", w) ?: 0f)} ${f(len("y1", h) ?: 0f)}L${f(len("x2", w) ?: 0f)} ${f(len("y2", h) ?: 0f)}"
                "polyline" -> polyPath(e.getAttribute("points"), close = false)
                "polygon" -> polyPath(e.getAttribute("points"), close = true)
                else -> null
            }
        }

        /** A fill or stroke value: none, a colour, or a gradient (with its fallback colour). */
        private fun paint(value: String, style: Style): Paint? {
            val v = value.trim()
            if (v.equals("none", ignoreCase = true) || v.isEmpty()) return null
            val current = cssColor(style.color) ?: 0xFF000000.toInt()
            if (v.startsWith("url(")) {
                val target = urlRef(v)
                val g = target?.let { gradient(it, current) }
                if (g != null) return g
                val fallback = v.substringAfter(')').trim()
                return if (fallback.isEmpty() || fallback == "none") null else cssColor(fallback, current)?.let { Paint.Solid(it) }
            }
            return cssColor(v, current)?.takeIf { it ushr 24 != 0 }?.let { Paint.Solid(it) }
        }

        /** A gradient element with what it takes from the ones it links to (href), or null if it is none. */
        private fun gradient(e: Element, current: Int): Paint? {
            val kind = e.name()
            if (kind != "linearGradient" && kind != "radialGradient") return null
            val chain = ArrayList<Element>()
            var g: Element? = e
            while (g != null && g !in chain && chain.size < 16) {
                chain += g
                g = ref(g.getAttributeNS(XLINK, "href").ifEmpty { g.getAttribute("href") })
            }
            fun attr(name: String): String? = chain.firstNotNullOfOrNull { it.getAttribute(name).ifEmpty { null } }
            val stopsOf = chain.firstOrNull { c -> c.children().any { it.name() == "stop" } } ?: return null
            var last = 0f
            val stops = stopsOf.children().filter { it.name() == "stop" }.map { s ->
                val p = props(s)
                val o = (s.getAttribute("offset").ifEmpty { null } ?: p["offset"])?.let(::fraction) ?: 0f
                last = maxOf(last, o)
                val c = cssColor(p["stop-color"] ?: "black", current) ?: 0xFF000000.toInt()
                Stop(last, withAlpha(c, p["stop-opacity"]?.let(::fraction) ?: 1f))
            }
            if (stops.isEmpty()) return null
            val userSpace = attr("gradientUnits") == "userSpaceOnUse"
            val t = transform(attr("gradientTransform"))
            val spread = when (attr("spreadMethod")) { "reflect" -> Spread.REFLECT; "repeat" -> Spread.REPEAT; else -> Spread.PAD }
            fun coord(name: String, default: String, of: Float): Float {
                val s = attr(name) ?: default
                return if (userSpace) length(s, of) ?: 0f else (if (s.trim().endsWith("%")) (length(s, 1f) ?: 0f) else s.trim().toFloatOrNull() ?: 0f)
            }
            return if (kind == "linearGradient") {
                Paint.Linear(coord("x1", "0%", width), coord("y1", "0%", height), coord("x2", "100%", width), coord("y2", "0%", height),
                    stops, userSpace, t, spread)
            } else {
                Paint.Radial(coord("cx", "50%", width), coord("cy", "50%", height), coord("r", "50%", diagonal()), stops, userSpace, t, spread)
            }
        }

        /** A clip-path value's parts (user space units only), in the coordinates the canvas starts in. */
        private fun clipOf(value: String, m: Affine, depth: Int): List<ClipPart>? {
            val c = urlRef(value) ?: return null
            if (c.name() != "clipPath" || c.getAttribute("clipPathUnits") == "objectBoundingBox") return null
            val at = m * transform(c.getAttribute("transform"))
            val parts = ArrayList<ClipPart>()
            fun add(e: Element, t: Affine, d: Int) {
                if (d > MAX_DEPTH) return
                val p = props(e)
                if (p["display"] == "none") return
                val here = t * transform(e.getAttribute("transform"))
                if (e.name() == "use") {
                    val target = ref(e.getAttributeNS(XLINK, "href").ifEmpty { e.getAttribute("href") }) ?: return
                    if (isAncestor(target, e)) return
                    add(target, here * Affine.translate(length(e.getAttribute("x")) ?: 0f, length(e.getAttribute("y")) ?: 0f), d + 1)
                    return
                }
                val path = shapePath(e) ?: return
                parts += ClipPart(path, here, (p["clip-rule"] ?: "nonzero") == "evenodd")
            }
            for (child in c.children()) add(child, at, depth + 1)
            return parts
        }

        companion object {
            /** Presentation attributes read from elements (CSS and style attributes can set them too). */
            private val PROPERTIES = listOf(
                "fill", "fill-opacity", "fill-rule", "stroke", "stroke-width", "stroke-opacity", "stroke-linecap",
                "stroke-linejoin", "stroke-miterlimit", "opacity", "display", "visibility", "color", "clip-path", "clip-rule",
                "stop-color", "stop-opacity",
            )
        }
    }
}

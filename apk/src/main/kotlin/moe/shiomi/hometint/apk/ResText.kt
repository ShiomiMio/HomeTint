// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.apk

import java.math.BigDecimal
import java.math.RoundingMode

/**
 * Resources as source (values XML, compiled XML files) that aapt2 turns back into exactly the values given: an icon
 * pack as an Android project. Text from users (names, descriptions, app labels) can hold anything; escaped here, it
 * stays text: no markup, reference, format string or quoting comes out of it.
 */
object ResText {
    /** [s] without what XML 1.0 can't hold: control characters other than tab, line feed and carriage return, U+FFFE and U+FFFF, lone surrogates. */
    fun clean(s: String): String {
        val b = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val c = s[i]
            when {
                c.isHighSurrogate() && i + 1 < s.length && s[i + 1].isLowSurrogate() -> {
                    b.append(c).append(s[i + 1])
                    i++
                }
                c.isSurrogate() -> {}
                c == '\t' || c == '\n' || c == '\r' -> b.append(c)
                c < ' ' || c == '￾' || c == '￿' -> {}
                else -> b.append(c)
            }
            i++
        }
        return b.toString()
    }

    /** XML character data or attribute text: & < > and " escaped. */
    fun xml(s: String): String = buildString(s.length) {
        for (c in s) when (c) {
            '&' -> append("&amp;")
            '<' -> append("&lt;")
            '>' -> append("&gt;")
            '"' -> append("&quot;")
            else -> append(c)
        }
    }

    /** Whitespace aapt2 trims before it looks for a reference ("@x", "?x"). */
    private fun space(c: Char) = c == ' ' || c == '\t' || c == '\n' || c == '\r'

    /**
     * A string resource's content in values XML that aapt2 reads back as exactly [s] (after [clean]): its escapes
     * (\\ \" \' \n \t, \@ and \? where a reference would start, after any whitespace), XML's, and the whole in
     * quotes where aapt2 would otherwise trim or join spaces.
     */
    fun string(s: String): String {
        val t = clean(s)
        val b = StringBuilder(t.length + 8)
        var leading = true
        t.forEachIndexed { i, c ->
            val first = leading
            if (!space(c)) leading = false
            when (c) {
                '\\' -> b.append("\\\\")
                '"' -> b.append("\\\"")
                '\'' -> b.append("\\'")
                '\n' -> b.append("\\n")
                '\t' -> b.append("\\t")
                '\r' -> b.append("\\u000d")
                '@', '?' -> {
                    if (first) b.append('\\')
                    b.append(c)
                }
                '&' -> b.append("&amp;")
                '<' -> b.append("&lt;")
                '>' -> b.append("&gt;")
                else -> b.append(c)
            }
        }
        return if (t.startsWith(' ') || t.endsWith(' ') || "  " in t) "\"$b\"" else b.toString()
    }

    /**
     * An attribute's value in an XML file aapt2 compiles (res/xml, res/drawable, the manifest) that it reads back as
     * exactly [s] (after [clean]): backslashes doubled, \@ and \? where a reference would start (after any
     * whitespace), XML's escapes, and line breaks and tabs as character references (an XML parser turns raw ones into
     * spaces). A plain attribute aapt2 would otherwise read as a typed value ("true", "007", "#abc", "12dp") gets one
     * escaped character: a value with an escape in it stays text (and "\e" is just "e").
     */
    fun attribute(s: String): String {
        val t = clean(s)
        val b = StringBuilder(t.length + 8)
        // (The escape goes before the last character that isn't one with a meaning after a backslash: t, n, u.)
        val mark = if (looksTyped(t)) t.indices.lastOrNull { t[it] !in "tnu" && !space(t[it]) && t[it] !in "&<>\"\\" } ?: -1 else -1
        var leading = true
        t.forEachIndexed { i, c ->
            val first = leading
            if (!space(c)) leading = false
            if (i == mark) b.append('\\')
            when (c) {
                '\\' -> b.append("\\\\")
                '@', '?' -> {
                    if (first) b.append('\\')
                    b.append(c)
                }
                '&' -> b.append("&amp;")
                '<' -> b.append("&lt;")
                '>' -> b.append("&gt;")
                '"' -> b.append("&quot;")
                '\n' -> b.append("&#10;")
                '\t' -> b.append("&#9;")
                '\r' -> b.append("&#13;")
                else -> b.append(c)
            }
        }
        return b.toString()
    }

    private val NUMBER = Regex("^[+-]?(\\d+\\.?\\d*|\\.\\d+)([eE][+-]?\\d+)?\\s*([a-zA-Z]+|%p?)?$")
    private val HEX = Regex("^[+-]?0[xX][0-9a-fA-F]+$")
    private val COLOR = Regex("^#[0-9a-fA-F]+$")

    /** What aapt2 would read as a boolean, number, dimension, fraction or colour in a plain attribute (generously). */
    private fun looksTyped(s: String): Boolean {
        val v = s.trim()
        return v.equals("true", true) || v.equals("false", true) || NUMBER.matches(v) || HEX.matches(v) || COLOR.matches(v)
    }

    /**
     * A typed value as resource XML writes it: "@drawable/x" and "@android:color/y" (a reference, named by [names]:
     * `type/name`, or `android:type/name` for the framework's), "true", "12", "0x1f", "#FF00FF00", "16dp", "-75%".
     */
    fun value(v: ResValue, names: (Int) -> String?): String = when (v.dataType) {
        ResValue.TYPE_REFERENCE -> "@" + (names(v.data) ?: error("no name for resource 0x%08x".format(v.data)))
        ResValue.TYPE_INT_DEC -> v.data.toString()
        ResValue.TYPE_INT_HEX -> "0x" + Integer.toHexString(v.data)
        ResValue.TYPE_INT_BOOLEAN -> (v.data != 0).toString()
        ResValue.TYPE_INT_COLOR_ARGB8 -> "#%08X".format(v.data)
        ResValue.TYPE_FLOAT -> number(Float.fromBits(v.data).toDouble())
        ResValue.TYPE_DIMENSION -> number(complex(v.data)) + (UNITS.getOrNull(v.data and 0xF) ?: error("dimension unit ${v.data and 0xF}"))
        ResValue.TYPE_FRACTION -> number(complex(v.data) * 100) + if (v.data and 0xF == 1) "%p" else "%"
        else -> error("value type 0x%02x".format(v.dataType))
    }

    /**
     * Values XML for [added]'s values (its files left out: they are files of their own), by res directory ("values",
     * "values-night", "values-zh-rCN"). Strings holding a % are formatted="false": text, not a format.
     */
    fun values(added: List<ResTable.Added>, names: (Int) -> String?): Map<String, String> {
        val byDir = LinkedHashMap<String, StringBuilder>()
        for (a in added) {
            if (a.isFile) continue
            val dir = if (a.config.qualifiers.isEmpty()) "values" else "values-" + a.config.qualifiers
            val b = byDir.getOrPut(dir) { StringBuilder("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<resources>\n") }
            a.items?.let { items ->
                b.append("    <array name=\"").append(a.name).append("\">\n")
                for (v in items) b.append("        <item>").append(xml(value(v, names))).append("</item>\n")
                b.append("    </array>\n")
                continue
            }
            val text = a.string?.let(::string) ?: xml(value(checkNotNull(a.value) { "a value without items has a string or a typed value" }, names))
            when (a.type) {
                "string" -> {
                    b.append("    <string name=\"").append(a.name).append('"')
                    if (a.string?.contains('%') == true) b.append(" formatted=\"false\"")
                    b.append('>').append(text).append("</string>\n")
                }
                "bool", "integer", "color", "dimen", "fraction" -> b.append("    <${a.type} name=\"${a.name}\">$text</${a.type}>\n")
                else -> b.append("    <item type=\"${a.type}\" name=\"${a.name}\">$text</item>\n")
            }
        }
        return byDir.mapValues { it.value.append("</resources>\n").toString() }
    }

    private val UNITS = listOf("px", "dp", "sp", "pt", "in", "mm")

    // TypedValue.complexToFloat: the signed 24-bit mantissa times its radix (23p0, 16p7, 8p15, 0p23).
    private val RADIX = doubleArrayOf(1.0 / (1 shl 8), 1.0 / (1 shl 15), 1.0 / (1 shl 23), 1.0 / (1L shl 31))

    private fun complex(data: Int): Double = (data and 0xffffff00.toInt()).toDouble() * RADIX[(data shr 4) and 3]

    private fun number(d: Double): String = BigDecimal(d).setScale(5, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()
}

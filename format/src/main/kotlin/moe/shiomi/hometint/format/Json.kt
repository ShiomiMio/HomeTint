// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.format

/**
 * A strict JSON reader and writer (RFC 8259) for data from outside: library info files, the community catalog, server
 * requests. No dependencies, so the app and the community server read JSON the same way. Nesting is limited
 * ([MAX_DEPTH]) and so is the input size (callers read at most what they accept), so a hostile file cannot exhaust
 * the stack or memory.
 *
 * Values: [Map] (String keys, insertion order; a repeated key keeps the first), [List], [String], [Long] (integers that
 * fit), [Double] (other numbers), [Boolean], null.
 */
object Json {
    const val MAX_DEPTH = 32

    class SyntaxException(message: String, val at: Int) : IllegalArgumentException("$message at $at")

    fun parse(text: String): Any? {
        val p = Parser(text)
        p.space()
        val v = p.value(0)
        p.space()
        if (p.i != text.length) throw SyntaxException("trailing characters", p.i)
        return v
    }

    /** [bytes] as UTF-8 (a leading byte-order mark is skipped). */
    fun parse(bytes: ByteArray): Any? = parse(String(bytes, Charsets.UTF_8).removePrefix("﻿"))

    /** [text] parsed as a JSON object, or null if it isn't valid JSON or isn't an object. */
    fun obj(text: String): Map<String, Any?>? = runCatching { parse(text) }.getOrNull().asObject()

    fun obj(bytes: ByteArray): Map<String, Any?>? = runCatching { parse(bytes) }.getOrNull().asObject()

    private class Parser(val s: String) {
        var i = 0

        fun space() {
            while (i < s.length && (s[i] == ' ' || s[i] == '\t' || s[i] == '\n' || s[i] == '\r')) i++
        }

        fun value(depth: Int): Any? {
            if (depth > MAX_DEPTH) throw SyntaxException("nested too deeply", i)
            if (i >= s.length) throw SyntaxException("unexpected end", i)
            return when (val c = s[i]) {
                '{' -> obj(depth)
                '[' -> array(depth)
                '"' -> string()
                't' -> word("true", true)
                'f' -> word("false", false)
                'n' -> word("null", null)
                else -> if (c == '-' || c in '0'..'9') number() else throw SyntaxException("unexpected '$c'", i)
            }
        }

        private fun word(w: String, v: Any?): Any? {
            if (!s.startsWith(w, i)) throw SyntaxException("expected $w", i)
            i += w.length
            return v
        }

        private fun obj(depth: Int): Map<String, Any?> {
            val out = LinkedHashMap<String, Any?>()
            i++
            space()
            if (i < s.length && s[i] == '}') {
                i++
                return out
            }
            while (true) {
                space()
                if (i >= s.length || s[i] != '"') throw SyntaxException("expected a key", i)
                val k = string()
                space()
                if (i >= s.length || s[i] != ':') throw SyntaxException("expected ':'", i)
                i++
                space()
                val v = value(depth + 1)
                if (k !in out) out[k] = v
                space()
                if (i >= s.length) throw SyntaxException("unexpected end", i)
                when (s[i]) {
                    ',' -> i++
                    '}' -> {
                        i++
                        return out
                    }
                    else -> throw SyntaxException("expected ',' or '}'", i)
                }
            }
        }

        private fun array(depth: Int): List<Any?> {
            val out = ArrayList<Any?>()
            i++
            space()
            if (i < s.length && s[i] == ']') {
                i++
                return out
            }
            while (true) {
                space()
                out += value(depth + 1)
                space()
                if (i >= s.length) throw SyntaxException("unexpected end", i)
                when (s[i]) {
                    ',' -> i++
                    ']' -> {
                        i++
                        return out
                    }
                    else -> throw SyntaxException("expected ',' or ']'", i)
                }
            }
        }

        private fun string(): String {
            val b = StringBuilder()
            i++
            while (true) {
                if (i >= s.length) throw SyntaxException("unterminated string", i)
                val c = s[i++]
                when {
                    c == '"' -> return b.toString()
                    c == '\\' -> {
                        if (i >= s.length) throw SyntaxException("unterminated escape", i)
                        when (val e = s[i++]) {
                            '"' -> b.append('"')
                            '\\' -> b.append('\\')
                            '/' -> b.append('/')
                            'b' -> b.append('\b')
                            'f' -> b.append('\u000C')
                            'n' -> b.append('\n')
                            'r' -> b.append('\r')
                            't' -> b.append('\t')
                            'u' -> {
                                if (i + 4 > s.length) throw SyntaxException("short \\u escape", i)
                                val hex = s.substring(i, i + 4)
                                if (!hex.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) throw SyntaxException("bad \\u escape", i)
                                b.append(hex.toInt(16).toChar())
                                i += 4
                            }
                            else -> throw SyntaxException("bad escape '\\$e'", i - 1)
                        }
                    }
                    c < ' ' -> throw SyntaxException("control character in string", i - 1)
                    else -> b.append(c)
                }
            }
        }

        private fun number(): Any {
            val start = i
            if (s[i] == '-') i++
            if (i >= s.length) throw SyntaxException("bad number", start)
            if (s[i] == '0') i++ else if (s[i] in '1'..'9') while (i < s.length && s[i] in '0'..'9') i++ else throw SyntaxException("bad number", start)
            var integer = true
            if (i < s.length && s[i] == '.') {
                integer = false
                i++
                if (i >= s.length || s[i] !in '0'..'9') throw SyntaxException("bad number", start)
                while (i < s.length && s[i] in '0'..'9') i++
            }
            if (i < s.length && (s[i] == 'e' || s[i] == 'E')) {
                integer = false
                i++
                if (i < s.length && (s[i] == '+' || s[i] == '-')) i++
                if (i >= s.length || s[i] !in '0'..'9') throw SyntaxException("bad number", start)
                while (i < s.length && s[i] in '0'..'9') i++
            }
            val t = s.substring(start, i)
            if (t.length > 40) throw SyntaxException("number too long", start)
            // (A number past a double's range, such as 1e999, can't be written back: refused as the out-of-range value it is.)
            val v: Any = if (integer) t.toLongOrNull() ?: t.toDouble() else t.toDouble()
            if (v is Double && !v.isFinite()) throw SyntaxException("number out of range", start)
            return v
        }
    }

    /** Writes [v] (the value types above, plus other [Number]s and [Iterable]s) as compact JSON. */
    fun write(v: Any?): String = StringBuilder().also { write(it, v) }.toString()

    private fun write(b: StringBuilder, v: Any?) {
        when (v) {
            null -> b.append("null")
            is String -> quote(b, v)
            is Boolean -> b.append(v)
            is Double, is Float -> {
                val d = (v as Number).toDouble()
                require(d.isFinite()) { "not a JSON number: $d" }
                b.append(if (d == Math.rint(d) && kotlin.math.abs(d) < 1e15) d.toLong().toString() else d.toString())
            }
            is Number -> b.append(v.toLong())
            is Map<*, *> -> {
                b.append('{')
                var first = true
                for ((k, x) in v) {
                    if (!first) b.append(',')
                    first = false
                    quote(b, k.toString())
                    b.append(':')
                    write(b, x)
                }
                b.append('}')
            }
            is Iterable<*> -> {
                b.append('[')
                var first = true
                for (x in v) {
                    if (!first) b.append(',')
                    first = false
                    write(b, x)
                }
                b.append(']')
            }
            else -> throw IllegalArgumentException("not a JSON value: ${v::class.java.name}")
        }
    }

    private fun quote(b: StringBuilder, s: String) {
        b.append('"')
        for (c in s) {
            when {
                c == '"' -> b.append("\\\"")
                c == '\\' -> b.append("\\\\")
                c == '\n' -> b.append("\\n")
                c == '\r' -> b.append("\\r")
                c == '\t' -> b.append("\\t")
                // Control characters, and the line separators some JavaScript readers treat as line breaks.
                c < ' ' || c == ' ' || c == ' ' -> b.append("\\u").append(String.format("%04x", c.code))
                else -> b.append(c)
            }
        }
        b.append('"')
    }
}

/** This value as a JSON object (null if it is anything else). */
@Suppress("UNCHECKED_CAST")
fun Any?.asObject(): Map<String, Any?>? = this as? Map<String, Any?>

fun Map<String, Any?>.str(key: String): String = this[key] as? String ?: ""

fun Map<String, Any?>.obj(key: String): Map<String, Any?>? = this[key].asObject()

fun Map<String, Any?>.list(key: String): List<Any?> = this[key] as? List<Any?> ?: emptyList()

/** An integer field; [default] when missing, not a whole number or out of the Long range. */
fun Map<String, Any?>.long(key: String, default: Long = 0): Long = when (val v = this[key]) {
    is Long -> v
    // (Not from a parsed text: an answer read where it was made.)
    is Int -> v.toLong()
    is Double -> if (v == Math.rint(v) && v >= Long.MIN_VALUE.toDouble() && v <= Long.MAX_VALUE.toDouble()) v.toLong() else default
    else -> default
}

fun Map<String, Any?>.int(key: String, default: Int = 0): Int = long(key, default.toLong()).let { if (it in Int.MIN_VALUE..Int.MAX_VALUE) it.toInt() else default }

fun Map<String, Any?>.bool(key: String, default: Boolean = false): Boolean = this[key] as? Boolean ?: default

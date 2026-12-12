// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.apk

/**
 * A typed value without a string (Res_value in ResourceTypes.h). Strings are separate because they live in the string
 * pool of the document or table that holds them: binary XML takes a [String] attribute, [ResTable] a string entry.
 */
class ResValue private constructor(val dataType: Int, val data: Int) {
    override fun equals(other: Any?) = other is ResValue && other.dataType == dataType && other.data == data
    override fun hashCode() = dataType * 31 + data
    override fun toString() = "ResValue(type=0x%02x, data=0x%08x)".format(dataType, data)

    companion object {
        const val TYPE_REFERENCE = 0x01
        const val TYPE_STRING = 0x03
        const val TYPE_FLOAT = 0x04
        const val TYPE_DIMENSION = 0x05
        const val TYPE_FRACTION = 0x06
        const val TYPE_INT_DEC = 0x10
        const val TYPE_INT_HEX = 0x11
        const val TYPE_INT_BOOLEAN = 0x12
        const val TYPE_INT_COLOR_ARGB8 = 0x1c

        private const val UNIT_PX = 0
        const val UNIT_DIP = 1
        private const val UNIT_SP = 2

        /** `@0xPPTTEEEE`: one of the package's own resources (0x7f…) or a framework one (0x01…). */
        fun reference(id: Int): ResValue {
            require(id ushr 24 != 0) { "not a resource id: 0x%08x".format(id) }
            return ResValue(TYPE_REFERENCE, id)
        }

        fun int(v: Int) = ResValue(TYPE_INT_DEC, v)
        fun hex(v: Int) = ResValue(TYPE_INT_HEX, v)

        /** Booleans are 0 or all bits set (0xFFFFFFFF), as aapt2 writes them. */
        fun bool(v: Boolean) = ResValue(TYPE_INT_BOOLEAN, if (v) -1 else 0)

        /** `#AARRGGBB`. */
        fun color(argb: Int) = ResValue(TYPE_INT_COLOR_ARGB8, argb)
        fun float(v: Float) = ResValue(TYPE_FLOAT, v.toRawBits())

        /** A dimension such as `16dp` ([UNIT_DIP]), in the complex format of TypedValue. */
        fun dimension(v: Float, unit: Int) = ResValue(TYPE_DIMENSION, complex(v) or (unit and 0xF))

        /** A fraction such as `16.7%` (pass 16.7f) or, with [parent], `16.7%p`. */
        fun fraction(percent: Float, parent: Boolean = false) =
            ResValue(TYPE_FRACTION, complex(percent / 100f) or if (parent) 1 else 0)

        /** Mantissa and radix of a complex value, chosen exactly as aapt2 encodes dimensions and fractions. */
        private fun complex(value: Float): Int {
            val neg = value < 0
            val f = if (neg) -value else value
            val bits = (f * (1 shl 23) + 0.5f).toLong()
            val (radix, shift) = when {
                bits and 0x7fffffL == 0L -> 0 to 23 // 23p0: an integer
                bits and -0x800000L == 0L -> 3 to 0 // 0p23: only fraction bits
                bits and -0x80000000L == 0L -> 2 to 8 // 8p15
                bits and -0x8000000000L == 0L -> 1 to 16 // 16p7
                else -> 0 to 23
            }
            var mantissa = ((bits ushr shift) and 0xffffffL).toInt()
            if (neg) mantissa = -mantissa and 0xffffff
            return (radix shl 4) or (mantissa shl 8)
        }
    }
}

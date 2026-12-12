// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.apk

/**
 * The configuration a resource value is for (ResTable_config): the qualifiers an icon pack needs, that is locale
 * (`zh-rCN`), night mode (`night`/`notnight`), density (`nodpi`, `anydpi`, `xxhdpi`, `480dpi`) and platform version
 * (`v31`). Everything left out matches any configuration.
 */
data class ResConfig(
    /** ISO 639-1 language, lower case ("zh"), or "" for any. */
    val language: String = "",
    /** ISO 3166-1 region, upper case ("CN"), or "" for any; needs a language. */
    val region: String = "",
    /** true = night, false = not night, null = either. */
    val night: Boolean? = null,
    /** Dots per inch, [DENSITY_NONE] (nodpi), [DENSITY_ANY] (anydpi), or 0 for the default (treated as mdpi). */
    val density: Int = 0,
    /** Minimum platform version (`vNN`), or 0. */
    val sdk: Int = 0,
) {
    init {
        require(language.isEmpty() || language.length == 2 && language.all { it in 'a'..'z' }) { "language: $language" }
        require(region.isEmpty() || language.isNotEmpty() && region.length == 2 && region.all { it in 'A'..'Z' }) {
            "region: $region"
        }
        require(density in 0..0xFFFF) { "density: $density" }
        require(sdk in 0..0xFFFF) { "sdk: $sdk" }
    }

    /** The qualifiers in aapt's order, as in a res directory name ("" for the default configuration). */
    val qualifiers: String
        get() = buildList {
            if (language.isNotEmpty()) add(language)
            if (region.isNotEmpty()) add("r$region")
            night?.let { add(if (it) "night" else "notnight") }
            if (density != 0) add(DENSITY_NAMES.entries.firstOrNull { it.value == density }?.key ?: "${density}dpi")
            if (sdk != 0) add("v$sdk")
        }.joinToString("-")

    override fun toString() = qualifiers.ifEmpty { "default" }

    /** Writes the 64-byte ResTable_config that current aapt2 writes. */
    internal fun write(out: LeBuffer) {
        val start = out.size
        out.u32(SIZE)
        out.u16(0).u16(0) // mcc, mnc
        writeChars(out, language)
        writeChars(out, region)
        out.u8(0).u8(0) // orientation, touchscreen
        out.u16(density)
        out.u8(0).u8(0).u8(0).u8(0) // keyboard, navigation, inputFlags, grammaticalInflection
        out.u16(0).u16(0) // screenWidth, screenHeight
        out.u16(sdk).u16(0) // sdkVersion, minorVersion
        out.u8(0) // screenLayout
        out.u8(when (night) { true -> UI_MODE_NIGHT_YES; false -> UI_MODE_NIGHT_NO; null -> 0 })
        out.zeros(SIZE - (out.size - start)) // smallestScreenWidthDp … localeNumberingSystem, padding
    }

    /** The CONFIG_* bits in which this configuration differs from [other] (ResTable_config::diff). */
    internal fun diff(other: ResConfig): Int = diff(bytes(), other.bytes())

    /** The 64-byte ResTable_config. */
    internal fun bytes(): ByteArray = LeBuffer(SIZE).also { write(it) }.toByteArray()

    private fun writeChars(out: LeBuffer, s: String) {
        out.u8(if (s.isEmpty()) 0 else s[0].code).u8(if (s.isEmpty()) 0 else s[1].code)
    }

    companion object {
        val DEFAULT = ResConfig()
        val NIGHT = ResConfig(night = true)

        private const val DENSITY_ANY = 0xFFFE
        const val DENSITY_NONE = 0xFFFF

        internal const val SIZE = 64
        private const val UI_MODE_NIGHT_NO = 0x10
        private const val UI_MODE_NIGHT_YES = 0x20
        internal const val CONFIG_LOCALE = 0x0004
        private const val CONFIG_DENSITY = 0x0100
        private const val CONFIG_VERSION = 0x0400
        internal const val CONFIG_UI_MODE = 0x1000

        /**
         * ResTable_config::diff over two 64-byte configurations (field offsets from ResourceTypes.h). Bits in which
         * they differ tell the platform which configuration changes must reload the resource; one bit too many only
         * costs a reload, so the locale fields are compared bytewise.
         */
        internal fun diff(a: ByteArray, b: ByteArray): Int {
            fun differs(from: Int, until: Int, mask: Int = 0xFF) = (from until until).any {
                (a[it].toInt() xor b[it].toInt()) and mask != 0
            }
            var d = 0
            if (differs(4, 6)) d = d or 0x0001 // mcc
            if (differs(6, 8)) d = d or 0x0002 // mnc
            if (differs(8, 12) || differs(36, 48) || differs(52, 61)) d = d or CONFIG_LOCALE // language … numbering
            if (differs(12, 13)) d = d or 0x0080 // orientation
            if (differs(13, 14)) d = d or 0x0008 // touchscreen
            if (differs(14, 16)) d = d or CONFIG_DENSITY
            if (differs(16, 17)) d = d or 0x0010 // keyboard
            if (differs(17, 18)) d = d or 0x0040 // navigation
            if (differs(18, 19, 0x0F)) d = d or 0x0020 // keysHidden, navHidden
            if (differs(19, 20)) d = d or 0x20000 // grammatical gender
            if (differs(20, 24) || differs(32, 36)) d = d or 0x0200 // screen size, screen size dp
            if (differs(24, 28)) d = d or CONFIG_VERSION
            if (differs(28, 29, 0xC0)) d = d or 0x4000 // layout direction
            if (differs(28, 29, 0x3F)) d = d or 0x0800 // screen layout
            if (differs(29, 30)) d = d or CONFIG_UI_MODE
            if (differs(30, 32)) d = d or 0x2000 // smallest screen width
            if (differs(48, 49, 0x03)) d = d or 0x8000 // round screen
            if (differs(49, 50)) d = d or 0x10000 // color mode
            return d
        }

        /**
         * A ResTable_config of [size] bytes at [at] as 64 bytes. Fields this table does not know (a larger config
         * from a newer aapt2) can never match a configuration written here, so a non-zero one marks the padding.
         */
        internal fun normalize(b: ByteArray, at: Int, size: Int): ByteArray {
            val c = ByteArray(SIZE)
            System.arraycopy(b, at, c, 0, minOf(size, SIZE))
            c[0] = SIZE.toByte(); c[1] = 0; c[2] = 0; c[3] = 0
            c[61] = 0; c[62] = 0; c[63] = 0 // padding
            if (size > SIZE && (SIZE until size).any { b[at + it].toInt() != 0 }) c[63] = 1
            return c
        }

        private val DENSITY_NAMES = linkedMapOf(
            "ldpi" to 120, "mdpi" to 160, "tvdpi" to 213, "hdpi" to 240, "xhdpi" to 320, "xxhdpi" to 480,
            "xxxhdpi" to 640, "nodpi" to DENSITY_NONE, "anydpi" to DENSITY_ANY,
        )

        /** Parses res directory qualifiers such as "", "night", "zh-rCN", "ja-night", "nodpi" or "anydpi-v31". */
        fun parse(qualifiers: String): ResConfig {
            var c = DEFAULT
            if (qualifiers.isEmpty()) return c
            for (q in qualifiers.split('-')) {
                c = when {
                    q.length == 2 && q.all { it in 'a'..'z' } && c.language.isEmpty() -> c.copy(language = q)
                    q.length == 3 && q[0] == 'r' && q.substring(1).all { it in 'A'..'Z' } && c.region.isEmpty() ->
                        c.copy(region = q.substring(1))
                    q == "night" && c.night == null -> c.copy(night = true)
                    q == "notnight" && c.night == null -> c.copy(night = false)
                    q in DENSITY_NAMES && c.density == 0 -> c.copy(density = DENSITY_NAMES.getValue(q))
                    q.endsWith("dpi") && q.dropLast(3).toIntOrNull() != null && c.density == 0 ->
                        c.copy(density = q.dropLast(3).toInt())
                    q.length > 1 && q[0] == 'v' && q.substring(1).toIntOrNull() != null && c.sdk == 0 ->
                        c.copy(sdk = q.substring(1).toInt())
                    else -> throw IllegalArgumentException("unsupported qualifier \"$q\" in \"$qualifiers\"")
                }
            }
            return c
        }
    }
}

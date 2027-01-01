// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app

import android.annotation.SuppressLint
import android.app.UiModeManager
import android.app.WallpaperManager
import android.content.Context
import android.os.Build
import android.provider.Settings
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.ui.graphics.Color
import moe.shiomi.hometint.mcu.dynamiccolor.ColorSpec
import moe.shiomi.hometint.mcu.dynamiccolor.DynamicColor
import moe.shiomi.hometint.mcu.dynamiccolor.DynamicScheme
import moe.shiomi.hometint.mcu.dynamiccolor.MaterialDynamicColors
import moe.shiomi.hometint.mcu.dynamiccolor.Variant
import moe.shiomi.hometint.mcu.hct.Hct
import moe.shiomi.hometint.mcu.scheme.SchemeContent
import moe.shiomi.hometint.mcu.scheme.SchemeExpressive
import moe.shiomi.hometint.mcu.scheme.SchemeFidelity
import moe.shiomi.hometint.mcu.scheme.SchemeFruitSalad
import moe.shiomi.hometint.mcu.scheme.SchemeMonochrome
import moe.shiomi.hometint.mcu.scheme.SchemeNeutral
import moe.shiomi.hometint.mcu.scheme.SchemeRainbow
import moe.shiomi.hometint.mcu.scheme.SchemeTonalSpot
import moe.shiomi.hometint.mcu.scheme.SchemeVibrant
import org.json.JSONObject

/**
 * The app's colour scheme: the system's dynamic colours, or a scheme generated from the system seed colour with a
 * chosen Material colour spec (2021 / 2025 / 2026) via material-color-utilities.
 */
object Theming {
    private const val OVERLAY_KEY = "theme_customization_overlay_packages"
    private const val PALETTE = "android.theme.customization.system_palette"
    private const val STYLE = "android.theme.customization.theme_style"

    fun scheme(ctx: Context, dark: Boolean, mode: ColorMode, style: SchemeStyle): ColorScheme {
        val spec = when (mode) {
            ColorMode.SYSTEM -> return if (dark) repairDark(ctx, dynamicDarkColorScheme(ctx)) else dynamicLightColorScheme(ctx)
            ColorMode.SPEC_2021 -> ColorSpec.SpecVersion.SPEC_2021
            ColorMode.SPEC_2025 -> ColorSpec.SpecVersion.SPEC_2025
            ColorMode.SPEC_2026 -> ColorSpec.SpecVersion.SPEC_2026
        }
        val s = dynamicScheme(style.variant ?: systemVariant(ctx), Hct.fromInt(seed(ctx)), dark, contrast(ctx), spec)
        val c = MaterialDynamicColors()
        fun r(d: DynamicColor) = Color(d.getArgb(s))
        return ColorScheme(
            primary = r(c.primary()), onPrimary = r(c.onPrimary()),
            primaryContainer = r(c.primaryContainer()), onPrimaryContainer = r(c.onPrimaryContainer()),
            inversePrimary = r(c.inversePrimary()),
            secondary = r(c.secondary()), onSecondary = r(c.onSecondary()),
            secondaryContainer = r(c.secondaryContainer()), onSecondaryContainer = r(c.onSecondaryContainer()),
            tertiary = r(c.tertiary()), onTertiary = r(c.onTertiary()),
            tertiaryContainer = r(c.tertiaryContainer()), onTertiaryContainer = r(c.onTertiaryContainer()),
            background = r(c.background()), onBackground = r(c.onBackground()),
            surface = r(c.surface()), onSurface = r(c.onSurface()),
            surfaceVariant = r(c.surfaceVariant()), onSurfaceVariant = r(c.onSurfaceVariant()),
            surfaceTint = r(c.surfaceTint()),
            inverseSurface = r(c.inverseSurface()), inverseOnSurface = r(c.inverseOnSurface()),
            error = r(c.error()), onError = r(c.onError()),
            errorContainer = r(c.errorContainer()), onErrorContainer = r(c.onErrorContainer()),
            outline = r(c.outline()), outlineVariant = r(c.outlineVariant()), scrim = r(c.scrim()),
            surfaceBright = r(c.surfaceBright()), surfaceDim = r(c.surfaceDim()),
            surfaceContainer = r(c.surfaceContainer()), surfaceContainerHigh = r(c.surfaceContainerHigh()),
            surfaceContainerHighest = r(c.surfaceContainerHighest()), surfaceContainerLow = r(c.surfaceContainerLow()),
            surfaceContainerLowest = r(c.surfaceContainerLowest()),
            primaryFixed = r(c.primaryFixed()), primaryFixedDim = r(c.primaryFixedDim()),
            onPrimaryFixed = r(c.onPrimaryFixed()), onPrimaryFixedVariant = r(c.onPrimaryFixedVariant()),
            secondaryFixed = r(c.secondaryFixed()), secondaryFixedDim = r(c.secondaryFixedDim()),
            onSecondaryFixed = r(c.onSecondaryFixed()), onSecondaryFixedVariant = r(c.onSecondaryFixedVariant()),
            tertiaryFixed = r(c.tertiaryFixed()), tertiaryFixedDim = r(c.tertiaryFixedDim()),
            onTertiaryFixed = r(c.onTertiaryFixed()), onTertiaryFixedVariant = r(c.onTertiaryFixedVariant()),
        )
    }

    /**
     * Some ROMs (ColorOS 17 measured) give a dark colour role the same value as its light one, e.g.
     * system_tertiary_container_dark == _light. Such a role is replaced by the dark-theme tone of its tonal palette
     * (container T30, on-container T90), which the ROM does generate correctly.
     */
    private fun repairDark(ctx: Context, s: ColorScheme): ColorScheme {
        if (Build.VERSION.SDK_INT < 34) return s
        fun same(light: Int, dark: Int) = ctx.getColor(light) == ctx.getColor(dark)
        fun c(id: Int) = Color(ctx.getColor(id))
        val r = android.R.color::class.java
        fun id(name: String) = r.getField(name).getInt(null)
        return runCatching {
            var out = s
            if (same(id("system_primary_container_light"), id("system_primary_container_dark"))) {
                out = out.copy(primaryContainer = c(android.R.color.system_accent1_700))
            }
            if (same(id("system_on_primary_container_light"), id("system_on_primary_container_dark"))) {
                out = out.copy(onPrimaryContainer = c(android.R.color.system_accent1_100))
            }
            if (same(id("system_secondary_container_light"), id("system_secondary_container_dark"))) {
                out = out.copy(secondaryContainer = c(android.R.color.system_accent2_700))
            }
            if (same(id("system_on_secondary_container_light"), id("system_on_secondary_container_dark"))) {
                out = out.copy(onSecondaryContainer = c(android.R.color.system_accent2_100))
            }
            if (same(id("system_tertiary_container_light"), id("system_tertiary_container_dark"))) {
                out = out.copy(tertiaryContainer = c(android.R.color.system_accent3_700))
            }
            if (same(id("system_on_tertiary_container_light"), id("system_on_tertiary_container_dark"))) {
                out = out.copy(onTertiaryContainer = c(android.R.color.system_accent3_100))
            }
            out
        }.getOrDefault(s)
    }

    private fun dynamicScheme(v: Variant, seed: Hct, dark: Boolean, contrast: Double, spec: ColorSpec.SpecVersion): DynamicScheme {
        val p = DynamicScheme.Platform.PHONE
        return when (v) {
            Variant.MONOCHROME -> SchemeMonochrome(seed, dark, contrast, spec, p)
            Variant.NEUTRAL -> SchemeNeutral(seed, dark, contrast, spec, p)
            Variant.VIBRANT -> SchemeVibrant(seed, dark, contrast, spec, p)
            Variant.EXPRESSIVE -> SchemeExpressive(seed, dark, contrast, spec, p)
            Variant.FIDELITY -> SchemeFidelity(seed, dark, contrast, spec, p)
            Variant.CONTENT -> SchemeContent(seed, dark, contrast, spec, p)
            Variant.RAINBOW -> SchemeRainbow(seed, dark, contrast, spec, p)
            Variant.FRUIT_SALAD -> SchemeFruitSalad(seed, dark, contrast, spec, p)
            else -> SchemeTonalSpot(seed, dark, contrast, spec, p)
        }
    }

    private fun overlay(ctx: Context): JSONObject? = try {
        Settings.Secure.getString(ctx.contentResolver, OVERLAY_KEY)?.let { JSONObject(it) }
    } catch (t: Throwable) {
        null
    }

    /** The system's seed colour: the chosen palette, else the wallpaper-derived key colour. */
    fun seed(ctx: Context): Int {
        overlay(ctx)?.optString(PALETTE)?.takeIf { it.isNotBlank() }?.let { hex ->
            hex.removePrefix("#").toLongOrNull(16)?.let { return (it or 0xFF000000).toInt() }
        }
        if (Build.VERSION.SDK_INT >= 34) return ctx.getColor(android.R.color.system_palette_key_color_primary_light)
        runCatching {
            WallpaperManager.getInstance(ctx).getWallpaperColors(WallpaperManager.FLAG_SYSTEM)?.primaryColor?.toArgb()
        }.getOrNull()?.let { return it }
        return ctx.getColor(android.R.color.system_accent1_500)
    }

    /** The colours of icons, by the names Android gives them in its palette. */
    class Palette(val accent1_100: Int, val accent3_200: Int, val neutral1_800: Int, val neutral2_700: Int)

    /** [wallpaperPalette] as last read, and when (reading the wallpaper's colours is a call to the system, for every icon). */
    @Volatile private var palette: Pair<Long, Palette?>? = null

    /**
     * The wallpaper's palette where the system makes none itself: HarmonyOS keeps Android's fixed blue in its palette
     * (4.2's SystemUI has nothing that sets it), and its home app shows the themes HomeTint draws, so their colours are
     * made here as Android makes them. Null anywhere else: there the system's palette is what launchers use.
     */
    fun wallpaperPalette(ctx: Context): Palette? {
        val now = android.os.SystemClock.elapsedRealtime()
        palette?.let { (at, p) -> if (now - at < 5_000) return p }
        val p = if (ctx.getColor(android.R.color.system_accent1_100) != FIXED_ACCENT1_100 || ctx.getColor(android.R.color.system_accent1_500) != FIXED_ACCENT1_500 ||
            overlay(ctx) != null || Launchers.home(ctx) !in moe.shiomi.hometint.format.HwtTheme.LAUNCHERS) null
        else runCatching { WallpaperManager.getInstance(ctx).getWallpaperColors(WallpaperManager.FLAG_SYSTEM)?.primaryColor?.toArgb() }.getOrNull()?.let(::paletteOf)
        palette = now to p
        return p
    }

    /** The palette Android's own style makes of [seed]. */
    internal fun paletteOf(seed: Int): Palette = paletteOf(Hct.fromInt(seed))

    /** The same of a [hue] alone (0 to 359). */
    internal fun paletteOfHue(hue: Int): Palette = paletteOf(Hct.from(hue.toDouble(), 48.0, 50.0))

    /** That palette's primary colour (tone 40, in [dark] mode 80). */
    internal fun accentOfHue(hue: Int, dark: Boolean): Int =
        dynamicScheme(Variant.TONAL_SPOT, Hct.from(hue.toDouble(), 48.0, 50.0), dark, 0.0, ColorSpec.SpecVersion.SPEC_2021).primary

    /** The hue of [argb], as [paletteOfHue] takes it. */
    internal fun hueOf(argb: Int): Int = Math.round(Hct.fromInt(argb).hue).toInt().mod(360)

    private fun paletteOf(seed: Hct): Palette {
        val s = dynamicScheme(Variant.TONAL_SPOT, seed, false, 0.0, ColorSpec.SpecVersion.SPEC_2021)
        return Palette(s.primaryPalette.tone(90), s.tertiaryPalette.tone(80), s.neutralPalette.tone(20), s.neutralVariantPalette.tone(30))
    }

    /** Android's palette while nothing sets it from the wallpaper (framework-res). */
    private const val FIXED_ACCENT1_100 = 0xFFC1E8FF.toInt()
    private const val FIXED_ACCENT1_500 = 0xFF007FAC.toInt()

    private fun systemVariant(ctx: Context): Variant = when (overlay(ctx)?.optString(STYLE)) {
        "VIBRANT" -> Variant.VIBRANT
        "EXPRESSIVE" -> Variant.EXPRESSIVE
        "SPRITZ" -> Variant.NEUTRAL
        "RAINBOW" -> Variant.RAINBOW
        "FRUIT_SALAD" -> Variant.FRUIT_SALAD
        "CONTENT" -> Variant.CONTENT
        "MONOCHROMATIC" -> Variant.MONOCHROME
        "FIDELITY" -> Variant.FIDELITY
        else -> Variant.TONAL_SPOT
    }

    @Volatile private var measured: Pair<String, ColorMode?>? = null

    /**
     * The colour spec the system's dynamic colours were made with, measured, never assumed from the Android version
     * (ROMs change the generator): the system's seed and style run through each spec and are compared with the role
     * colours and tonal palettes the system publishes; the closest wins. Null when the system colours can't be read.
     * The same method as NavTint's.
     */
    fun systemSpec(ctx: Context): ColorMode? {
        val key = "${overlay(ctx)}|${seed(ctx)}|${contrast(ctx)}"
        measured?.let { (k, v) -> if (k == key) return v }
        val v = runCatching { measure(ctx) }.getOrNull()
        measured = key to v
        return v
    }

    // The system's published colours by name: which of them exist depends on the Android version, so there is no
    // R.color constant to use.
    @SuppressLint("DiscouragedApi")
    private fun measure(ctx: Context): ColorMode? {
        val res = ctx.resources
        fun published(name: String): Int? {
            val id = res.getIdentifier(name, "color", "android")
            return if (id == 0) null else runCatching { ctx.getColor(id) }.getOrNull()
        }
        val c = MaterialDynamicColors()
        val roles = listOf(
            "primary" to c.primary(), "on_primary" to c.onPrimary(), "primary_container" to c.primaryContainer(),
            "on_primary_container" to c.onPrimaryContainer(), "secondary" to c.secondary(),
            "secondary_container" to c.secondaryContainer(), "on_secondary_container" to c.onSecondaryContainer(),
            "tertiary" to c.tertiary(), "tertiary_container" to c.tertiaryContainer(), "surface" to c.surface(),
            "on_surface" to c.onSurface(), "surface_variant" to c.surfaceVariant(), "on_surface_variant" to c.onSurfaceVariant(),
            "surface_container" to c.surfaceContainer(), "surface_container_high" to c.surfaceContainerHigh(),
            "surface_container_low" to c.surfaceContainerLow(), "outline" to c.outline(), "outline_variant" to c.outlineVariant(),
        )
        // Tonal palette shade -> tone, as Android names system_accent1_100 etc.
        val shades = listOf(0 to 100, 10 to 99, 50 to 95, 100 to 90, 200 to 80, 300 to 70, 400 to 60, 500 to 50, 600 to 40,
            700 to 30, 800 to 20, 900 to 10, 1000 to 0)
        val seed = Hct.fromInt(seed(ctx))
        val variant = systemVariant(ctx)
        val k = contrast(ctx)
        var best: ColorMode? = null
        var bestDist = Long.MAX_VALUE
        var samples = 0
        // On an exact tie the earlier one is kept (2025 is what current Android uses).
        for ((mode, spec) in listOf(ColorMode.SPEC_2025 to ColorSpec.SpecVersion.SPEC_2025,
            ColorMode.SPEC_2026 to ColorSpec.SpecVersion.SPEC_2026, ColorMode.SPEC_2021 to ColorSpec.SpecVersion.SPEC_2021)) {
            val light = dynamicScheme(variant, seed, false, k, spec)
            val dark = dynamicScheme(variant, seed, true, k, spec)
            var dist = 0L
            samples = 0
            fun add(actual: Int?, expected: Int) {
                if (actual == null) return
                dist += Math.abs(((actual shr 16) and 0xFF) - ((expected shr 16) and 0xFF)) +
                    Math.abs(((actual shr 8) and 0xFF) - ((expected shr 8) and 0xFF)) + Math.abs((actual and 0xFF) - (expected and 0xFF))
                samples++
            }
            for ((name, role) in roles) {
                add(published("system_${name}_light"), role.getArgb(light))
                add(published("system_${name}_dark"), role.getArgb(dark))
            }
            for ((name, palette) in listOf("accent1" to light.primaryPalette, "accent2" to light.secondaryPalette,
                "accent3" to light.tertiaryPalette, "neutral1" to light.neutralPalette, "neutral2" to light.neutralVariantPalette)) {
                for ((shade, tone) in shades) add(published("system_${name}_$shade"), palette.tone(tone))
            }
            if (dist < bestDist) {
                bestDist = dist
                best = mode
            }
        }
        return if (samples == 0) null else best
    }

    private fun contrast(ctx: Context): Double =
        if (Build.VERSION.SDK_INT >= 34) (ctx.getSystemService(Context.UI_MODE_SERVICE) as UiModeManager).contrast.toDouble() else 0.0
}

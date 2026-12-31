// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package moe.shiomi.hometint.app.ui

import android.content.Context
import moe.shiomi.hometint.R
import moe.shiomi.hometint.app.ColorMode
import moe.shiomi.hometint.app.SchemeStyle
import moe.shiomi.hometint.core.GenMode
import moe.shiomi.hometint.core.Resolver
import moe.shiomi.hometint.core.Rules

object Labels {
    fun stage(ctx: Context, s: Rules.Stage) = ctx.getString(
        when (s) {
            Rules.Stage.LIBRARY -> R.string.stage_library
            Rules.Stage.NATIVE -> R.string.stage_native
            Rules.Stage.SYSTEM -> R.string.stage_system
            Rules.Stage.GENERATED -> R.string.stage_generated
        },
    )

    /** The app's icon left as it is: ColorOS' own name for that icon style ([oplus]), elsewhere none of that. */
    fun original(oplus: Boolean): Int = if (oplus) R.string.source_art else R.string.source_original

    /** ([oplus]: Launchers.isOplus, asked for once a page.) */
    fun source(ctx: Context, s: Resolver.Source, oplus: Boolean) = ctx.getString(
        when (s) {
            Resolver.Source.RULE_FILE -> R.string.source_file
            Resolver.Source.RULE_PKG -> R.string.source_borrow_app
            Resolver.Source.RULE_REDRAW -> R.string.source_borrow_redraw
            Resolver.Source.LIBRARY -> R.string.stage_library
            Resolver.Source.NATIVE -> R.string.stage_native
            Resolver.Source.SYSTEM -> R.string.stage_system
            Resolver.Source.GENERATED -> R.string.stage_generated
            Resolver.Source.ORIGINAL -> original(oplus)
        },
    )

    fun genMode(ctx: Context, m: GenMode) = ctx.getString(
        when (m) {
            GenMode.AUTO -> R.string.mode_auto
            GenMode.SILHOUETTE -> R.string.mode_silhouette
            GenMode.LUMA -> R.string.mode_luma
            GenMode.LUMA_INVERSE -> R.string.mode_luma_inverse
        },
    )

    fun colorMode(ctx: Context, m: ColorMode) = ctx.getString(
        when (m) {
            ColorMode.SYSTEM -> R.string.color_system
            ColorMode.SPEC_2021 -> R.string.color_2021
            ColorMode.SPEC_2025 -> R.string.color_2025
            ColorMode.SPEC_2026 -> R.string.color_2026
        },
    )

    fun style(ctx: Context, s: SchemeStyle) = ctx.getString(
        when (s) {
            SchemeStyle.AUTO -> R.string.style_auto
            SchemeStyle.TONAL_SPOT -> R.string.style_tonal_spot
            SchemeStyle.NEUTRAL -> R.string.style_neutral
            SchemeStyle.VIBRANT -> R.string.style_vibrant
            SchemeStyle.EXPRESSIVE -> R.string.style_expressive
            SchemeStyle.FIDELITY -> R.string.style_fidelity
            SchemeStyle.CONTENT -> R.string.style_content
            SchemeStyle.RAINBOW -> R.string.style_rainbow
            SchemeStyle.FRUIT_SALAD -> R.string.style_fruit_salad
            SchemeStyle.MONOCHROME -> R.string.style_monochrome
        },
    )

    fun percent(scale: Float) = "${Math.round(scale * 100)}%"
}

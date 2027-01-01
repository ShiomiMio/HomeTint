// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

// Theme, spacing tokens and window measures shared by every page.
package moe.shiomi.hometint.app.ui

import android.annotation.SuppressLint
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import moe.shiomi.hometint.app.NightMode
import moe.shiomi.hometint.app.Theming
import moe.shiomi.hometint.app.UiPrefs

@Composable
fun isDark(): Boolean = when (UiPrefs.night) {
    NightMode.SYSTEM -> isSystemInDarkTheme()
    NightMode.LIGHT -> false
    NightMode.DARK -> true
}

@Composable
fun HomeTintTheme(dark: Boolean, content: @Composable () -> Unit) {
    val ctx = LocalContext.current
    val mode = UiPrefs.colorMode
    val style = UiPrefs.style
    val scheme = remember(dark, mode, style) { Theming.scheme(ctx, dark, mode, style) }
    // Korean breaks lines between words (at spaces), not inside them (phrase-based breaking, Android 13+).
    // German's long compounds break with a hyphen, where a syllable ends, rather than anywhere.
    val language = LocalConfiguration.current.locales[0].language
    val base = MaterialTheme.typography
    val typography = remember(language, base) {
        when (language) {
            "ko" -> base.each { it.copy(lineBreak = LineBreak.Simple.copy(wordBreak = LineBreak.WordBreak.Phrase)) }
            "de" -> base.each { it.copy(hyphens = Hyphens.Auto) }
            else -> base
        }
    }
    MaterialExpressiveTheme(colorScheme = scheme, motionScheme = MotionScheme.expressive(), typography = typography, content = content)
}

/** Every style of [this] changed by [change]. */
private fun Typography.each(change: (TextStyle) -> TextStyle): Typography {
    fun TextStyle.p() = change(this)
    return copy(
        displayLarge = displayLarge.p(), displayMedium = displayMedium.p(), displaySmall = displaySmall.p(),
        headlineLarge = headlineLarge.p(), headlineMedium = headlineMedium.p(), headlineSmall = headlineSmall.p(),
        titleLarge = titleLarge.p(), titleMedium = titleMedium.p(), titleSmall = titleSmall.p(),
        bodyLarge = bodyLarge.p(), bodyMedium = bodyMedium.p(), bodySmall = bodySmall.p(),
        labelLarge = labelLarge.p(), labelMedium = labelMedium.p(), labelSmall = labelSmall.p(),
        displayLargeEmphasized = displayLargeEmphasized.p(), displayMediumEmphasized = displayMediumEmphasized.p(),
        displaySmallEmphasized = displaySmallEmphasized.p(), headlineLargeEmphasized = headlineLargeEmphasized.p(),
        headlineMediumEmphasized = headlineMediumEmphasized.p(), headlineSmallEmphasized = headlineSmallEmphasized.p(),
        titleLargeEmphasized = titleLargeEmphasized.p(), titleMediumEmphasized = titleMediumEmphasized.p(),
        titleSmallEmphasized = titleSmallEmphasized.p(), bodyLargeEmphasized = bodyLargeEmphasized.p(),
        bodyMediumEmphasized = bodyMediumEmphasized.p(), bodySmallEmphasized = bodySmallEmphasized.p(),
        labelLargeEmphasized = labelLargeEmphasized.p(), labelMediumEmphasized = labelMediumEmphasized.p(),
        labelSmallEmphasized = labelSmallEmphasized.p(),
    )
}

/**
 * Material 3 spacing system tokens (m3.material.io/styles/spacing/tokens; space100 = 8 dp). Material says to use them
 * for custom layouts instead of hard-coded values; Compose Material 3 has no public API for them yet.
 */
object Spacing {
    val Space25 = 2.dp
    val Space50 = 4.dp
    val Space100 = 8.dp
    val Space150 = 12.dp
    val Space200 = 16.dp
    private val Space250 = 20.dp
    val Space300 = 24.dp
    val Space500 = 40.dp
    val Space600 = 48.dp
    val Space700 = 56.dp
    val Space800 = 64.dp
}

/**
 * The app's language: a key for results built with strings outside composition, so they follow a per-app language
 * change (the activities handle it themselves, configChanges="locale|layoutDirection", instead of being recreated).
 */
@Composable
fun localeKey(): Any = LocalConfiguration.current.locales

/**
 * This window's width, which m3's breakpoints are about (in a split, the pane's). Before the first layout the window
 * container can still read 0; the configuration's width (the same window's) stands in for that frame.
 */
@SuppressLint("ConfigurationScreenWidthHeight")
@Composable
fun windowWidthDp(): Dp {
    val width = LocalWindowInfo.current.containerDpSize.width
    return if (width > 0.dp) width else LocalConfiguration.current.screenWidthDp.dp
}

/** Window margins (m3 breakpoints): 16 dp compact, 24 dp from medium (600 dp) up. */
@Composable
fun windowMargin(): Dp = if (windowWidthDp() >= MEDIUM_WIDTH) Spacing.Space300 else Spacing.Space200

/** Where m3's medium window class starts. */
val MEDIUM_WIDTH = 600.dp

/** Where m3's expanded window class starts: a rail instead of the bar, dialogs instead of bottom sheets. */
val EXPANDED_WIDTH = 840.dp

/**
 * Page background: Surface container, with lighter list items (Surface bright) on it, and the app bar keeping this
 * colour on scroll (the app bar guideline's transparent configuration), rather than the stock filling bar on a Surface
 * page: the lighter items set the list apart from the page, as in NavTint.
 */
@Composable
fun pageColor(): Color = MaterialTheme.colorScheme.surfaceContainer

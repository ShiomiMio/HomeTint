// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

// A row of this phone's icons as HomeTint draws them now: on the start page and above the icon look's settings.
package moe.shiomi.hometint.app.ui

import android.content.Context
import android.content.Intent
import android.provider.MediaStore
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.unit.Dp
import androidx.core.net.toUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import moe.shiomi.hometint.R
import moe.shiomi.hometint.app.Theming
import moe.shiomi.hometint.app.UiPrefs
import moe.shiomi.hometint.app.data.AppEntry
import moe.shiomi.hometint.app.data.Apps
import moe.shiomi.hometint.app.data.IconPackExport
import moe.shiomi.hometint.app.data.PackLook
import moe.shiomi.hometint.app.data.Previews
import moe.shiomi.hometint.app.data.Store
import moe.shiomi.hometint.core.Keys
import moe.shiomi.hometint.core.Rules

/** The apps and what draws them (read off the main thread); [pack]: as this icon pack has them. */
internal class PreviewData(
    val apps: List<AppEntry>,
    val rules: Rules,
    val colors: Map<String, String>,
    val revision: Long,
    val pack: IconPackExport.Record? = null,
) {
    val look = pack?.let(PackLook::of)
    /** What tells its pictures from those of the settings as they are, in the previews' cache. */
    val of = if (pack == null) "" else ":${pack.library}:${pack.size}:${look?.id}"
}

/** [PreviewData] as the settings are now, followed as they change; [of]: as icon pack [of] is made from them. */
@Composable
internal fun rememberPreviewData(of: IconPackExport.Record? = null): State<PreviewData?> {
    val ctx = LocalContext.current
    val tick = Store.tick.intValue
    val resumed = LocalResumeCount.current
    return produceState(null, tick, resumed, of) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val c = of?.let(IconPackExport::configFor) ?: Store.config
                PreviewData(Apps.load(ctx), Store.previewRules(c), Store.colorMap(c, null), Store.revision, of)
            }.getOrNull() ?: value
        }
    }
}

/** The apps most home screens have first (phone, messages, browser, camera…), then the others. */
private fun familiar(ctx: Context, apps: List<AppEntry>): List<AppEntry> {
    val asks = listOf(
        Intent(Intent.ACTION_DIAL), Intent(Intent.ACTION_SENDTO, "smsto:".toUri()), Intent(Intent.ACTION_VIEW, "https://example.com".toUri()),
        Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA), Intent(Settings.ACTION_SETTINGS),
        Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_CALENDAR), Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_GALLERY),
        Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_MUSIC), Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_EMAIL),
        Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_CALCULATOR),
    )
    val first = asks.mapNotNull { i ->
        val pkg = runCatching { ctx.packageManager.resolveActivity(i, 0)?.activityInfo?.packageName }.getOrNull()
        apps.firstOrNull { it.pkg == pkg }
    }.distinct()
    return first + (apps - first.toSet())
}

/** The apps a strip shows; [colored]: only those with a colour icon of HomeTint's. */
@Composable
internal fun rememberFamiliar(data: PreviewData?, colored: Boolean = false): List<AppEntry> {
    val ctx = LocalContext.current
    val apps = if (colored) remember(data) { data?.run { apps.filter { (colors[it.activityTarget] ?: colors[it.pkg] ?: "-") != "-" } } } else data?.apps
    val picked = produceState(emptyList<AppEntry>(), apps) {
        if (apps != null) value = withContext(Dispatchers.IO) { runCatching { familiar(ctx, apps) }.getOrDefault(apps) }.take(MOST)
    }
    return picked.value
}

/** How far the size of the colour icons goes up: as long as it changes one app's (Previews.largest); [shaped]: they all fill a shape. */
@Composable
internal fun rememberLargest(data: PreviewData?, shaped: Boolean): Float {
    val apps = data?.apps
    val colors = data?.colors
    val most by produceState(Keys.MAX_SCALE, colors, apps) {
        if (colors != null && apps != null) value = withContext(Dispatchers.IO) { Previews.largest(apps, colors) { ensureActive() } }
    }
    return if (shaped) 1f else most
}

/** More icons than any strip has room for aren't drawn. */
private const val MOST = 24

/** As many of [apps]' Monet ([color]: colour) icons as fit side by side, [size] each; decorative (the row or page names them). */
@Composable
internal fun IconStrip(data: PreviewData?, apps: List<AppEntry>, dark: Boolean, size: Dp, modifier: Modifier = Modifier, color: Boolean = false) {
    val ctx = LocalContext.current
    val px = LocalResources.current.getDimensionPixelSize(R.dimen.list_icon)
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val gap = Spacing.Space100
        val n = ((maxWidth + gap) / (size + gap)).toInt().coerceIn(1, MOST)
        Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
            // (Its place is kept while the apps are read: the page doesn't move.)
            if (data == null || apps.isEmpty()) androidx.compose.foundation.layout.Spacer(Modifier.padding(top = size))
            else apps.take(n).forEach { e ->
                if (color) PreviewImage("color:${e.activityTarget}:${data.revision}:$dark${data.of}", size) {
                    if (data.look != null) Previews.packIcon(ctx, e, data.colors, data.look, px, dark) else Previews.colorIcon(ctx, e, data.colors, px, dark, launcher = data.pack == null)
                }
                else PreviewImage("app:${e.activityTarget}:${data.revision}:$dark${data.of}", size, { Previews.drawerIcon(ctx, e, px) }) {
                    Previews.forApp(ctx, e, data.rules, px, dark).bitmap
                }
            }
        }
    }
}

/** The icons in light and in dark mode at once, each on its own mode's list colour: one card. */
@Composable
internal fun IconLook(modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val data = rememberPreviewData().value
    val apps = rememberFamiliar(data)
    Column(modifier.fillMaxWidth().clip(MaterialTheme.shapes.large)) {
        listOf(false, true).forEach { dark ->
            val scheme = remember(dark, UiPrefs.colorMode, UiPrefs.style) { Theming.scheme(ctx, dark, UiPrefs.colorMode, UiPrefs.style) }
            MaterialExpressiveTheme(colorScheme = scheme) {
                IconStrip(data, apps, dark, Spacing.Space600,
                    Modifier.background(MaterialTheme.colorScheme.surfaceBright).padding(horizontal = Spacing.Space200, vertical = Spacing.Space150))
            }
        }
    }
}

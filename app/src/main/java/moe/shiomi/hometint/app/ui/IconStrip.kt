// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

// A row of this phone's icons as HomeTint draws them now: on the start page and above the icon look's settings.
package moe.shiomi.hometint.app.ui

import android.content.Context
import android.content.Intent
import android.provider.MediaStore
import android.provider.Settings
import androidx.annotation.WorkerThread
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
import moe.shiomi.hometint.app.LauncherShape
import moe.shiomi.hometint.app.Theming
import moe.shiomi.hometint.app.UiPrefs
import moe.shiomi.hometint.app.data.AppEntry
import moe.shiomi.hometint.app.data.Apps
import moe.shiomi.hometint.app.data.Config
import moe.shiomi.hometint.app.data.IconPackExport
import moe.shiomi.hometint.app.data.PackColors
import moe.shiomi.hometint.app.data.PackLook
import moe.shiomi.hometint.app.data.PreviewKeys
import moe.shiomi.hometint.app.data.Previews
import moe.shiomi.hometint.app.data.Store
import moe.shiomi.hometint.core.Keys
import moe.shiomi.hometint.core.Resolver
import moe.shiomi.hometint.core.Rules

/**
 * The apps and what draws them, by the settings [config] at this [revision] (see [previewData]); [pack]: as this icon
 * pack has them. [keys]: what each app's pictures are cached under (PreviewKeys), [around] as they were then
 * (Previews.surroundings).
 */
internal class PreviewData(
    val apps: List<AppEntry>,
    val rules: Rules,
    val colors: Map<String, String>,
    val config: Config,
    val revision: Long,
    val pack: IconPackExport.Record?,
    val look: PackLook?,
    private val around: String,
    private val keys: Map<String, String>,
) {
    private val here = apps.associateBy { it.activityTarget }

    /** [e] as it was installed then: a page may have it from before an update. */
    fun app(e: AppEntry): AppEntry = here[e.activityTarget] ?: e

    /** What [e]'s picture of this [kind] is cached under, in light or [dark]. (An app that isn't among them: for this revision alone.) */
    fun key(kind: String, e: AppEntry, dark: Boolean): String = "$kind:${keys[e.activityTarget] ?: (e.activityTarget + "@" + revision)}:$dark"

    /** Whether these are the settings still. */
    fun ofNow(): Boolean = Store.revision == revision && Store.config === config

    /** Whether all it was read from is still as it was: what is drawn from it is what [key] stands for. */
    @WorkerThread
    fun current(ctx: Context): Boolean = ofNow() && Previews.surroundings(ctx) == around
}

/** The last one read for the settings as they are: a page opened over another one starts with its pictures. */
@Volatile
private var latest: PreviewData? = null

/** [PreviewData] as the settings are now; [of]: as icon pack [of] is made from them. */
@WorkerThread
internal fun previewData(ctx: Context, of: IconPackExport.Record? = null): PreviewData {
    // (Before all that is read: with a change meanwhile it isn't current any more.)
    val revision = Store.revision
    val now = Store.config
    val around = Previews.surroundings(ctx)
    // (The layers of other apps, kept from an earlier version or day of theirs.)
    Resolver.clearCache()
    val c = of?.let(IconPackExport::configFor) ?: now
    val look = of?.let(PackLook::of)
    val apps = Apps.load(ctx)
    val rules = Store.previewRules(c)
    val colors = Store.colorMap(c, null)
    // (An app a pack has no icon for goes by the icon it has now: Previews.ownIcon.)
    val given = if (c === now) listOf(colors) else listOf(colors, Store.colorMap(now, null))
    val common = listOf(PreviewKeys.settings(c), around, of?.let { listOf(it.library, it.size, look?.id, it.tint) }).joinToString("\n")
    val made = PreviewKeys(rules, given, common, PreviewKeys.here(ctx))
    val keys = apps.associate { it.activityTarget to made.of(it.pkg, it.component.className, it.info.applicationInfo.sourceDir) }
    return PreviewData(apps, rules, colors, now, revision, of, look, around, keys).also { if (of == null) latest = it }
}

/** [PreviewData] as the settings are now, followed as they change; [of]: as icon pack [of] is made from them. */
@Composable
internal fun rememberPreviewData(of: IconPackExport.Record? = null): State<PreviewData?> {
    val ctx = LocalContext.current
    val tick = Store.tick.intValue
    val resumed = LocalResumeCount.current
    val shape = LauncherShape.changes.intValue
    return produceState(if (of == null) latest?.takeIf { it.ofNow() } else null, tick, resumed, shape, of) {
        value = withContext(Dispatchers.IO) { runCatching { previewData(ctx, of) }.getOrNull() ?: value }
    }
}

/**
 * App [e]'s Monet ([color]: colour) icon by [d], in light or [dark], [size] on the page. Every page draws it here, so a
 * picture one has drawn is there at once on the next. An app without a Monet icon shows the icon the launcher keeps.
 */
@Composable
internal fun AppPicture(d: PreviewData, e: AppEntry, color: Boolean, dark: Boolean, size: Dp) {
    val ctx = LocalContext.current
    val px = LocalResources.current.getDimensionPixelSize(R.dimen.list_icon)
    val app = d.app(e)
    val current = { d.current(ctx) }
    if (color) PreviewImage(d.key("color", app, dark), size, current = current) {
        if (d.look != null) Previews.packIcon(ctx, app, d.colors, d.look, px, dark) else Previews.colorIcon(ctx, app, d.colors, px, dark, launcher = d.pack == null)
    }
    else PreviewImage(d.key("app", app, dark), size, { Previews.drawerIcon(ctx, app, px) }, current = current) {
        Previews.forApp(ctx, app, d.rules, px, dark, own = d.pack?.tint?.let { PackColors.pair(it, dark) }).bitmap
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
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val gap = Spacing.Space100
        val n = ((maxWidth + gap) / (size + gap)).toInt().coerceIn(1, MOST)
        Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
            // (Its place is kept while the apps are read: the page doesn't move.)
            if (data == null || apps.isEmpty()) androidx.compose.foundation.layout.Spacer(Modifier.padding(top = size))
            else apps.take(n).forEach { AppPicture(data, it, color, dark, size) }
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

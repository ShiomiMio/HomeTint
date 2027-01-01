// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package moe.shiomi.hometint.app.ui

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.ListItemShapes
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.core.graphics.drawable.toBitmap
import androidx.core.net.toUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import moe.shiomi.hometint.R
import moe.shiomi.hometint.app.Edition
import moe.shiomi.hometint.app.Launchers
import moe.shiomi.hometint.app.UiPrefs
import moe.shiomi.hometint.app.Xposed
import moe.shiomi.hometint.app.data.HwtThemes
import moe.shiomi.hometint.app.data.HyperOsIcons
import moe.shiomi.hometint.app.data.IconPackExport
import moe.shiomi.hometint.app.data.Store
import moe.shiomi.hometint.format.HwtTheme

/**
 * The next step to icons on the home screen where they come from an icon pack (the no-root edition; the module's on a
 * home app it doesn't work in), until it is taken: a launcher that applies icon packs, then a pack, then choosing the
 * pack in that launcher, then (when it isn't already) making that launcher the home app.
 */
internal sealed interface Guide {
    /** [samsung]: One UI Home, which shows icon packs through Theme Park. */
    class Launcher(val samsung: Boolean) : Guide
    data object Make : Guide
    /** Huawei's and Honor's home apps, which show icons only from a theme: a library first, then a theme made of one. */
    data object Library : Guide
    data object Theme : Guide
    /** [pack]: its name; [pkg]: its package. */
    class Apply(val launcher: Launchers.PackLauncher, val pack: String, val pkg: String) : Guide
    class Home(val launcher: Launchers.PackLauncher, val open: Intent) : Guide
    /** The home app shows a pack's update once the pack is chosen again (vivo's, ColorOS': UiPrefs.repick). */
    class Repick(val launcher: Launchers.PackLauncher, val pack: String) : Guide

    companion object {
        fun of(ctx: Context): Guide? {
            // (Huawei's and Honor's launchers take themes, not icon packs: made on the Make page.)
            val home = Launchers.home(ctx)
            if (home in HwtTheme.LAUNCHERS) return when {
                Edition.MODULE || !HwtThemes.shown(ctx) || HwtThemes.made(ctx) -> null
                Store.config.libraries.isEmpty() -> Library
                else -> Theme
            }
            val launcher = Launchers.forPacks(ctx).firstOrNull()
            // (In either edition, however the pack was first applied: the home app shows its update only once it is
            // chosen again.)
            UiPrefs.repick(ctx)?.let { pkg ->
                // (Whether the module draws the update by itself shows once LSPosed has connected.)
                if (Edition.MODULE && Xposed.waiting()) return null
                val record = IconPackExport.records(ctx).firstOrNull { it.pkg == pkg }
                if (launcher != null && launcher.pkg == home && record != null &&
                    IconPackExport.installed(ctx, pkg) != null &&
                    !Launchers.redrawsPacks(ctx, launcher.pkg)) return Repick(launcher, record.name)
                UiPrefs.setRepick(ctx, null)
            }
            if (Edition.MODULE && (HyperOsIcons.supported || Launchers.hooksHome(home))) return null
            // (Again when the pack was uninstalled since, or no launcher here shows one any more: nothing HomeTint does
            // reaches a home screen then.)
            launcher ?: return Launcher(home == Launchers.SAMSUNG)
            val pack = IconPackExport.records(ctx)
                .firstOrNull { IconPackExport.installed(ctx, it.pkg) != null } ?: return Make
            if (!UiPrefs.guideDone(ctx)) return Apply(launcher, pack.name, pack.pkg)
            // (The pack shows only on the home screen of the launcher that applies it: the default one is listed first.)
            if (UiPrefs.guideHomeDone(ctx) || launcher.pkg == home) return null
            return Launchers.homeSettings(ctx)?.let { Home(launcher, it) }
        }
    }
}

/** The [next] step on a page, with what its button does; [show] puts it among the page's groups. */
internal class GuideState(val next: Guide?, private val header: String, private val act: (Guide) -> Unit) {
    fun show(list: LazyListScope) {
        val g = next ?: return
        list.group(header, 1, id = "guide") { _, shapes -> GuideItem(g, shapes) { act(g) } }
    }
}

/** The next step as page [page] (its failures) shows it; [key]: looked up again when it changes. */
@Composable
internal fun rememberGuide(nav: Nav, page: String, key: Int = 0): GuideState {
    val ctx = LocalContext.current
    val resumed = LocalResumeCount.current
    val made = IconPackExport.recordsTick.intValue
    val tick = Store.tick.intValue
    val none = remember(tick) { Store.config.libraries.isEmpty() }
    var again by remember { mutableIntStateOf(0) }
    val guide by produceState<Guide?>(null, resumed, made, again, key, none, HwtThemes.tick.intValue) {
        value = withContext(Dispatchers.IO) { runCatching { Guide.of(ctx) }.getOrNull() }
    }
    val getLauncher = rememberLauncherGetter(page)
    return GuideState(guide, stringResource(if (guide is Guide.Repick) R.string.icon_packs else R.string.guide_header)) { g ->
        when (g) {
            is Guide.Launcher -> getLauncher(g.samsung)
            // (On top of the packs page: back there it shows the pack being made, and starts the system's
            // install confirmation, which an app's page may only start while in front.)
            Guide.Make -> {
                nav.open(Dest.IconPacks)
                PackEditActivity.open(ctx)
            }
            Guide.Library -> nav.open(Dest.AddLibrary)
            Guide.Theme -> nav.open(Dest.Themes)
            is Guide.Apply -> {
                // (Done once the launcher's screen opens: choosing the pack there is the user's.)
                if (openOrSay(ctx, page, g.launcher.open(g.pkg))) {
                    UiPrefs.setGuideDone(ctx)
                    again++
                }
            }
            is Guide.Repick -> if (openOrSay(ctx, page, g.launcher.open)) {
                UiPrefs.setRepick(ctx, null)
                again++
            }
            is Guide.Home -> if (openOrSay(ctx, page, g.open)) {
                UiPrefs.setGuideHomeDone(ctx)
                again++
            }
        }
    }
}

/** Launchers that apply icon packs, each opened at its own website (which leads to the stores it is in). */
private val LAUNCHERS = listOf("Lawnchair" to "https://lawnchair.app", "Nova Launcher" to "https://novalauncher.com", "Kvaesitso" to "https://kvaesitso.mm20.de")

/** The way to a launcher that applies icon packs. On One UI Theme Park's page in the Galaxy Store; elsewhere which one, first. */
@Composable
internal fun rememberLauncherGetter(page: String): (samsung: Boolean) -> Unit {
    val ctx = LocalContext.current
    var choosing by rememberSaveable { mutableStateOf(false) }
    if (choosing) LauncherDialog(page) { choosing = false }
    return { samsung ->
        if (!samsung) choosing = true
        else openOrSay(ctx, page, Intent(Intent.ACTION_VIEW, "samsungapps://ProductDetail/${Launchers.THEME_PARK}".toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

@Composable
private fun LauncherDialog(page: String, onDone: () -> Unit) {
    val ctx = LocalContext.current
    ChoiceDialog(
        title = stringResource(R.string.get_launcher_title), options = LAUNCHERS.map { (name, url) -> url to name }, selected = null,
        confirm = stringResource(R.string.open), onDismiss = onDone,
    ) { url ->
        onDone()
        openOrSay(ctx, page, Intent(Intent.ACTION_VIEW, url.toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

/** The guide's step: what to do and why, and the button that does it. */
@Composable
internal fun GuideItem(g: Guide, shapes: ListItemShapes, onAction: () -> Unit) {
    val ctx = LocalContext.current
    val (title, summary, action) = when (g) {
        is Guide.Launcher -> Triple(stringResource(R.string.guide_launcher),
            stringResource(if (g.samsung) R.string.guide_launcher_summary_samsung else R.string.guide_launcher_summary), stringResource(if (g.samsung) R.string.open else R.string.get_launcher))
        Guide.Make -> Triple(stringResource(R.string.guide_make), stringResource(R.string.guide_make_summary), stringResource(R.string.create))
        Guide.Library -> Triple(stringResource(R.string.guide_library), stringResource(R.string.guide_library_summary), stringResource(R.string.add))
        Guide.Theme -> Triple(stringResource(R.string.install_hwt), null, stringResource(R.string.open))
        is Guide.Apply -> Triple(stringResource(R.string.guide_apply, g.launcher.appLabel), stringResource(R.string.guide_apply_summary, g.pack),
            stringResource(R.string.open))
        is Guide.Repick -> Triple(stringResource(R.string.guide_repick, g.pack), stringResource(
            if (g.launcher.pkg == Launchers.SAMSUNG) R.string.guide_repick_summary_samsung else R.string.guide_repick_summary,
        ), stringResource(R.string.open))
        is Guide.Home -> Triple(stringResource(R.string.guide_home, g.launcher.label), stringResource(R.string.guide_home_summary),
            stringResource(R.string.open))
    }
    // (The app where the pack is chosen, else the launcher to make the home app.)
    val launcher = (g as? Guide.Apply)?.launcher?.appPkg ?: (g as? Guide.Home)?.launcher?.pkg ?: (g as? Guide.Repick)?.launcher?.pkg
    val button = @Composable { FilledTonalButton(shapes = ButtonDefaults.shapes(), onClick = onAction) { Text(action) } }
    val under = buttonUnder(action, summary)
    SegmentedListItem(
        verticalAlignment = listItemAlignment(),
        shapes = shapes,
        colors = segmentedColors(),
        leadingContent = {
            if (launcher != null) {
                val px = with(LocalDensity.current) { Spacing.Space700.roundToPx() }
                PreviewImage("guide:$launcher", Spacing.Space700) {
                    runCatching { ctx.packageManager.getApplicationIcon(launcher).toBitmap(px, px) }.getOrNull()
                }
            } else ListIcon(when (g) {
                Guide.Make -> R.drawable.ic_grid_view
                Guide.Library -> R.drawable.ic_library_add
                Guide.Theme -> R.drawable.ic_file_open
                else -> R.drawable.ic_info
            })
        },
        supportingContent = textAndButton(summary, button.takeIf { under }),
        trailingContent = button.takeIf { !under },
    ) { Text(title) }
}

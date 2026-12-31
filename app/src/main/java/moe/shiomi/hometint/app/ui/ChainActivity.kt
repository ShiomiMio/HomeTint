// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package moe.shiomi.hometint.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.shiomi.hometint.R
import moe.shiomi.hometint.app.Edition
import moe.shiomi.hometint.app.LauncherBridge
import moe.shiomi.hometint.app.Launchers
import moe.shiomi.hometint.app.data.Config
import moe.shiomi.hometint.app.data.Failures
import moe.shiomi.hometint.app.data.HyperOsIcons
import moe.shiomi.hometint.app.data.IconPacks
import moe.shiomi.hometint.app.data.PackShape
import moe.shiomi.hometint.app.data.Previews
import moe.shiomi.hometint.app.data.Store
import moe.shiomi.hometint.app.data.SystemIcons
import moe.shiomi.hometint.app.data.ThemedScope
import moe.shiomi.hometint.core.GenMode
import moe.shiomi.hometint.core.Keys
import moe.shiomi.hometint.core.Rules

/** This page's failures (data/Failures.kt). */
private const val EFFECTS = "effects"

/** Below this window height (m3's compact class) the preview scrolls with the page instead of staying in sight. */
private val PINNED_FROM = 480.dp

/**
 * How icons look: this phone's icons as they come out now, then what decides it: where an app's icon comes from, its
 * size and generation method, where icons show, and what they are drawn with in the launcher.
 */
class ChainActivity : ComposeActivity() {
    override val dest get() = Dest.Chain

    @Composable
    override fun Content() = ChainScreen(ActivityNav(this))
}

@Composable
internal fun ChainScreen(nav: Nav) {
    val ctx = LocalContext.current
    val tick = Store.tick.intValue
    val c = remember(tick) { Store.config }
    // System icon files are ColorOS' own: on other launchers that stage finds nothing, so it isn't listed there (it
    // stays in the saved order).
    val oplus = remember { Launchers.isOplus(ctx) }
    val resumed = LocalResumeCount.current
    // Back on this page: root may have been granted in the meantime (nothing happens while there's nothing to do).
    LaunchedEffect(resumed) { Store.syncSystemIcons() }
    val hidden = remember(tick) { if (oplus) emptyList() else c.chain.filter { it.stage == Rules.Stage.SYSTEM } }
    // (Stages not listed here as they are saved now, not as they were when a handle was first touched.)
    val stages = remember {
        Reorder(c.chain - hidden.toSet(), { it.stage }) { list ->
            Store.update { now -> now.copy(chain = list + now.chain.filter { e -> list.none { it.stage == e.stage } }) }
        }
    }
    LaunchedEffect(tick, stages.held) { stages.show(Store.config.chain.filter { oplus || it.stage != Rules.Stage.SYSTEM }) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val undoText = stringResource(R.string.undo)
    val resetText = stringResource(R.string.reset_done)

    val monetHeader = stringResource(R.string.section_mono)
    val colorHeader = stringResource(R.string.section_color)
    val scaleLabel = stringResource(R.string.scale)
    val showHeader = stringResource(R.string.section_home_screen)
    val hyperOs = HyperOsIcons.supported
    val moduleActive = Edition.moduleActiveState()
    val rows = effectRows()
    val iconRows = rows - COLOR_ROWS
    val colorRows = rows.filter { it in COLOR_ROWS }
    val packs by produceState(emptyList<IconPacks.Pack>(), resumed, "pack" in iconRows) {
        if ("pack" in iconRows) value = withContext(Dispatchers.IO) { runCatching { IconPacks.list(ctx, own = true) }.getOrDefault(emptyList()) }
    }
    val colorData = if (colorRows.isEmpty()) null else rememberPreviewData().value
    val colorApps = rememberFamiliar(colorData, colored = true)
    val colorLargest = rememberLargest(colorData, shaped = c.colorShape != null || c.fillShape)
    var choosingPack by rememberSaveable { mutableStateOf(false) }
    val pinned = LocalWindowInfo.current.containerDpSize.height >= PINNED_FROM
    Page(title = stringResource(R.string.icon_effects), onBack = nav.back, snackbar = snackbar, failures = EFFECTS) {
        if (pinned) stickyHeader(key = "look", contentType = "look") {
            Box(Modifier.background(pageColor()).padding(top = Spacing.Space200, bottom = Spacing.Space100)) { IconLook() }
        } else item(key = "look", contentType = "look") { IconLook(Modifier.padding(top = Spacing.Space200)) }
        item(contentType = "header") { GroupHeader(stringResource(R.string.section_order)) }
        item(contentType = "order") {
            Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
                stages.items.forEachIndexed { i, s ->
                    key(s.stage) {
                        SegmentedListItem(
                            verticalAlignment = listItemAlignment(),
                            onClick = {
                                Store.update { now -> now.copy(chain = now.chain.map { if (it.stage == s.stage) it.copy(enabled = !s.enabled) else it }) }
                            },
                            shapes = ListItemDefaults.segmentedShapes(index = i, count = stages.items.size),
                            colors = segmentedColors(),
                            interactionSource = stages.interaction(s.stage),
                            modifier = Modifier.switchRow(s.enabled).reordered(stages, s.stage),
                            leadingContent = { DragHandle(stages, s.stage) },
                            trailingContent = { SettingSwitch(s.enabled) },
                        ) { Text(Labels.stage(ctx, s.stage)) }
                    }
                }
            }
        }

        // What belongs to a source, right under them: how its icons are generated, and which of a library's are used.
        if (stages.items.any { it.stage == Rules.Stage.GENERATED && it.enabled }) group(null, 1, id = "gen_mode") { _, shapes ->
            ChoiceRow(stringResource(R.string.section_gen_mode), shapes, GenMode.entries.map { it to Labels.genMode(ctx, it) }, c.genMode) { m ->
                Store.update { it.copy(genMode = m) }
            }
        }
        // (A library's icon for one phone's Contacts, Camera, Clock… also for this phone's app of that kind.)
        if (stages.items.any { it.stage == Rules.Stage.LIBRARY && it.enabled }) group(null, 1, id = "kind") { _, shapes ->
            SettingItem(R.drawable.ic_collections, stringResource(R.string.same_kind), stringResource(R.string.same_kind_summary), c.sameKind, shapes) { on ->
                Store.update { it.copy(sameKind = on) }
            }
        }

        group(monetHeader, 1, id = "size") { _, shapes ->
            ScaleItem(c.scale, scaleLabel, shapes, overline = true) { s -> Store.update { it.copy(scale = Rules.clampScale(s)) } }
        }

        // The same for the colour icons, with some of them as they come out now.
        group(colorHeader, colorRows.size, key = { colorRows[it] }, id = "color") { i, shapes ->
            when (colorRows[i]) {
                "color_look" -> IconStrip(
                    colorData, colorApps, isDark(), Spacing.Space600,
                    Modifier.clip(shapes.shape).background(MaterialTheme.colorScheme.surfaceBright).padding(horizontal = Spacing.Space200, vertical = Spacing.Space150),
                    color = true,
                )
                "color_shape" -> ChoiceRow(
                    stringResource(R.string.pack_shape), shapes,
                    // (The first: each icon as its library or its app's settings say. The second: Config.fillShape.)
                    listOf(
                        (false to null) to stringResource(R.string.shape_library),
                        (true to null) to stringResource(R.string.follow_system),
                        (false to PackShape.SYSTEM) to stringResource(R.string.pack_shape_default),
                        (false to PackShape.CIRCLE) to stringResource(R.string.pack_shape_circle),
                        (false to PackShape.SQUARE) to stringResource(R.string.pack_shape_square),
                        (false to PackShape.COOKIE) to stringResource(R.string.pack_shape_cookie),
                        (false to PackShape.ARCH) to stringResource(R.string.pack_shape_arch),
                    ),
                    (c.fillShape && c.colorShape == null) to c.colorShape,
                    supporting = if (c.fillShape || c.colorShape != null) stringResource(R.string.fill_shape_summary) else null,
                ) { (fill, shape) -> Store.update { it.copy(fillShape = fill, colorShape = shape) } }
                else -> ScaleItem(c.colorSize.coerceAtMost(colorLargest), scaleLabel, shapes, colorLargest, overline = true) { s ->
                    Store.update { it.copy(colorScale = Rules.clampScale(s)) }
                }
            }
        }

        group(showHeader, iconRows.size, key = { iconRows[it] }, id = "scope") { i, shapes ->
            when (iconRows[i]) {
                "scope" -> ChoiceRow(
                    stringResource(R.string.themed_scope), shapes,
                    // (The launchers with Monet icons as pictures have no themed icons of the system's to follow.)
                    listOf(ThemedScope.HOME to stringResource(R.string.scope_home),
                        ThemedScope.SYSTEM to stringResource(if ("monet" in iconRows) R.string.scope_all else R.string.scope_system)),
                    c.scope,
                ) { v -> Store.update { it.copy(scope = v) } }
                "monet" -> SettingItem(R.drawable.ic_palette, stringResource(R.string.section_mono), null, c.monetPictures, shapes) { on ->
                    Store.update { it.copy(monetPictures = on) }
                }
                "pack" -> NavItem(
                    R.drawable.ic_grid_view, stringResource(R.string.launcher_pack),
                    if (c.launcherPack.isEmpty()) stringResource(R.string.launcher_pack_none)
                    else packs.firstOrNull { it.pkg == c.launcherPack }?.label ?: c.launcherPack,
                    shapes,
                ) { choosingPack = true }
                // Colour icons outside the launcher (ColorOS' icon files, HyperOS' theme; root): what it does, or why
                // it doesn't. (HyperOS: turning it on asks LSPosed for the system framework, ThemeGuard's scope; not yet
                // tried on a Xiaomi phone.)
                "system" -> {
                    val problem = if (!c.systemIcons) null else systemIconsProblem(hyperOs)
                    SettingItem(
                        R.drawable.ic_apps, stringResource(R.string.system_icons),
                        stringResource(problem ?: if (hyperOs) R.string.system_icons_summary_hyperos else R.string.system_icons_summary),
                        c.systemIcons, shapes, error = problem != null,
                        overline = if (hyperOs) stringResource(R.string.experimental) else null,
                    ) { on ->
                        Failures.clear(EFFECTS, "scope")
                        Store.update { it.copy(systemIcons = on) }
                        if (on && hyperOs && moduleActive) askSystemScope()
                    }
                }
            }
        }

        // Everything on this page as it was at first. (Only while something shown differs: otherwise it would do nothing. A
        // stage not listed here is left out of the comparison: saving puts it last, where it changes nothing.)
        val atDefaults = c.chain.filter { it !in hidden } == Config.DEFAULT_CHAIN.filter { d -> hidden.none { it.stage == d.stage } } &&
            defaults(c, rows).copy(chain = c.chain) == c
        if (!atDefaults) group(null, 1, id = "reset") { _, shapes ->
            NavItem(R.drawable.ic_reset_settings, stringResource(R.string.reset_chain), null, shapes) {
                // At once, with Undo (m3 snackbar), instead of asking first.
                val before = Store.config
                Store.update { defaults(it, rows) }
                scope.launch {
                    snackbar.currentSnackbarData?.dismiss()
                    val r = snackbar.showSnackbar(resetText, actionLabel = undoText, duration = SnackbarDuration.Long)
                    if (r == SnackbarResult.ActionPerformed) Store.update { defaults(it, rows, before) }
                }
            }
        }
    }

    if (choosingPack) ChoiceDialog(
        title = stringResource(R.string.launcher_pack),
        options = listOf("" to stringResource(R.string.launcher_pack_none)) + packs.map { it.pkg to it.label },
        selected = c.launcherPack,
        confirm = stringResource(R.string.apply),
        onDismiss = { choosingPack = false },
    ) { v ->
        choosingPack = false
        Store.update { it.copy(launcherPack = v) }
    }
}

/** What this page offers for the launcher, by row: only what does something on this phone, in this edition. */
@Composable
internal fun effectRows(): List<String> {
    val ctx = LocalContext.current
    val tick = Store.tick.intValue
    val c = remember(tick) { Store.config }
    val oplus = remember { Launchers.isOplus(ctx) }
    val resumed = LocalResumeCount.current
    val hyperOs = HyperOsIcons.supported
    val moduleActive = Edition.moduleActiveState()
    // An icon pack drawn by HomeTint on a launcher that reads none (the module's PackLayer), with every feature of the
    // format: the installed packs, HomeTint's own too. (One UI Home: hooked for icon packs alone, PackLaunchers.)
    val packRow = Edition.MODULE && remember { Launchers.current(ctx) in Keys.NO_ICON_PACKS || Launchers.home(ctx) == Keys.SAMSUNG_LAUNCHER }
    // (HyperOS' own launcher: the pack is drawn into the theme, HyperOsPack, so it is offered while those icons are on.)
    val themePack = Edition.MODULE && hyperOs && !packRow && c.systemIcons
    // The shape and size of the colour icons, where there are any and HomeTint draws them on the launcher itself.
    val colorRows = c.hasColor() && Previews.looksHere(c)
    // One UI Home, vivo's launcher: Monet icons too, where these show no themed icons of HomeTint's by themselves.
    // (vivo's framework draws the icons of a pack chosen in the phone's settings itself: none there meanwhile.)
    val monetRow = Edition.MODULE && remember(resumed) {
        when (Launchers.current(ctx)) {
            Keys.SAMSUNG_LAUNCHER -> true
            in Keys.PACK_LAUNCHERS -> PackShape.launcherPack(ctx) == null
            else -> false
        }
    }
    // (A One UI Home without the parts for it has them everywhere.)
    val homeAlone by produceState(LauncherBridge.homeAlone, resumed, monetRow) {
        if (monetRow && Launchers.current(ctx) == Keys.SAMSUNG_LAUNCHER) value = withContext(Dispatchers.IO) { LauncherBridge.query(ctx)?.let { LauncherBridge.homeAlone } }
    }
    // Where Monet icons show: HomeTint's home screen only, or wherever the system's themed-icon switch says.
    // (ColorOS launcher only: others follow the system switch. System icons: ColorOS' icon files, HyperOS' theme.)
    // (Where Monet icons show is the module's choice; system icon files need root: neither in the no-root edition.)
    return buildList {
        if (oplus && moduleActive) add("scope")
        if (monetRow) add("monet")
        if (monetRow && c.monetPictures && homeAlone != false) add("scope")
        if (packRow) add("pack")
        if ((oplus || hyperOs) && Edition.MODULE) add("system")
        if (themePack) add("pack")
        if (colorRows) addAll(COLOR_ROWS)
    }
}

/** Those of [effectRows] about the colour icons, in a group of their own. */
private val COLOR_ROWS = listOf("color_look", "color_shape", "color_size")

/** [c] with what this page sets as in [from]; of the launcher's options only the ones it shows ([rows]). */
private fun defaults(c: Config, rows: List<String>, from: Config = Config()): Config = c.copy(
    chain = from.chain, scale = from.scale, genMode = from.genMode, sameKind = from.sameKind,
    scope = if ("scope" in rows) from.scope else c.scope,
    monetPictures = if ("monet" in rows) from.monetPictures else c.monetPictures,
    launcherPack = if ("pack" in rows) from.launcherPack else c.launcherPack,
    fillShape = if ("color_shape" in rows) from.fillShape else c.fillShape,
    colorShape = if ("color_shape" in rows) from.colorShape else c.colorShape,
    colorScale = if ("color_size" in rows) from.colorScale else c.colorScale,
    systemIcons = if ("system" in rows) from.systemIcons else c.systemIcons,
)

/** Asks LSPosed for the system framework (ThemeGuard's scope); a refusal is said on the page, with a way to ask again. */
private fun askSystemScope() {
    HyperOsIcons.requestScope { failure ->
        if (failure != null) Failures.show(Failures.Failure(EFFECTS, "scope", { it.getString(R.string.system_icons_no_scope) }, failure, R.string.retry) { askSystemScope() })
    }
}

/** Why the system's icon files (ColorOS) or theme (HyperOS) don't carry HomeTint's icons; null: they do. */
private fun systemIconsProblem(hyperOs: Boolean): Int? = if (hyperOs) when (HyperOsIcons.problem) {
    null -> null
    HyperOsIcons.Problem.NO_ROOT -> R.string.system_icons_no_root
    HyperOsIcons.Problem.NO_SCOPE -> R.string.system_icons_no_scope
    HyperOsIcons.Problem.THEME -> R.string.system_icons_replaced
    HyperOsIcons.Problem.FAILED -> R.string.system_icons_failed
} else when (SystemIcons.problem) {
    null -> null
    SystemIcons.Problem.NO_ROOT -> R.string.system_icons_no_root
    SystemIcons.Problem.ART_PLUS_OFF -> R.string.system_icons_art_off
    SystemIcons.Problem.THEME -> R.string.system_icons_theme
    SystemIcons.Problem.STYLE -> R.string.system_icons_style
    SystemIcons.Problem.FAILED -> R.string.system_icons_failed
}

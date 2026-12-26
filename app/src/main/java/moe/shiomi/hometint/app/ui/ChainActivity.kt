// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package moe.shiomi.hometint.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.shiomi.hometint.R
import moe.shiomi.hometint.app.Edition
import moe.shiomi.hometint.app.Launchers
import moe.shiomi.hometint.app.data.Config
import moe.shiomi.hometint.app.data.Failures
import moe.shiomi.hometint.app.data.HyperOsIcons
import moe.shiomi.hometint.app.data.IconPacks
import moe.shiomi.hometint.app.data.PackShape
import moe.shiomi.hometint.app.data.StageEntry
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
    // One list for the page's whole life, brought up to date after each change: a drag handle keeps the one it first saw.
    val stages = remember { mutableStateListOf<StageEntry>().apply { addAll(c.chain - hidden.toSet()) } }
    var dragging by remember { mutableIntStateOf(-1) }
    LaunchedEffect(tick, dragging) {
        // (Not under the finger: what is dragged is saved when it is let go.)
        val now = Store.config.chain.filter { oplus || it.stage != Rules.Stage.SYSTEM }
        if (dragging < 0 && stages.toList() != now) {
            stages.clear()
            stages.addAll(now)
        }
    }
    var offset by remember { mutableFloatStateOf(0f) }
    var itemHeight by remember { mutableIntStateOf(0) }
    val gapPx = with(LocalDensity.current) { ListItemDefaults.SegmentedGap.toPx() }
    val moveUp = stringResource(R.string.move_up)
    val moveDown = stringResource(R.string.move_down)
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val undoText = stringResource(R.string.undo)
    val resetText = stringResource(R.string.chain_reset_done)

    // (Stages not listed here as they are saved now, not as they were when a handle was first touched.)
    fun save() = Store.update { now -> now.copy(chain = stages.toList() + now.chain.filter { e -> stages.none { it.stage == e.stage } }) }
    fun move(from: Int, to: Int) {
        if (to !in stages.indices || from == to) return
        stages.add(to, stages.removeAt(from))
    }

    val globalScaleHeader = stringResource(R.string.section_global_scale)
    val scaleLabel = stringResource(R.string.scale)
    val showHeader = stringResource(R.string.section_icons)
    val hyperOs = HyperOsIcons.supported
    val moduleActive = Edition.moduleActiveState()
    // An icon pack drawn by HomeTint on a launcher that reads none (the module's PackLayer), with every feature of the
    // format: the installed packs, HomeTint's own too. (One UI Home: hooked for icon packs alone, PackLaunchers.)
    val packRow = Edition.MODULE && remember { Launchers.current(ctx) in Keys.NO_ICON_PACKS || Launchers.home(ctx) == Keys.SAMSUNG_LAUNCHER }
    // (HyperOS' own launcher: the pack is drawn into the theme, HyperOsPack, so it is offered while those icons are on.)
    val themePack = Edition.MODULE && hyperOs && !packRow && c.systemIcons
    // Colour icons kept as made: as drawn inside the shape's circle, or filling the shape (Launcher3Hooks.filled).
    val fillRow = Edition.MODULE && remember { Launchers.fillsShape() }
    // One UI Home, vivo's launcher: Monet icons too, where these show no themed icons of HomeTint's by themselves.
    // (vivo's framework draws the icons of a pack chosen in the phone's settings itself: none there meanwhile.)
    val monetRow = Edition.MODULE && remember(resumed) {
        when (Launchers.current(ctx)) {
            Keys.SAMSUNG_LAUNCHER -> true
            in Keys.PACK_LAUNCHERS -> PackShape.launcherPack(ctx) == null
            else -> false
        }
    }
    val packs by produceState(emptyList<IconPacks.Pack>(), resumed, packRow || themePack) {
        if (packRow || themePack) value = withContext(Dispatchers.IO) { runCatching { IconPacks.list(ctx, own = true) }.getOrDefault(emptyList()) }
    }
    var choosingPack by rememberSaveable { mutableStateOf(false) }
    // Where Monet icons show: HomeTint's home screen only, or wherever the system's themed-icon switch says.
    // (ColorOS launcher only: others follow the system switch. System icons: ColorOS' icon files, HyperOS' theme.)
    // (Where Monet icons show is the module's choice; system icon files need root: neither in the no-root edition.)
    val iconRows = buildList {
        if (oplus && moduleActive) add("scope")
        if (monetRow) add("monet")
        if (packRow) add("pack")
        if (fillRow) add("fill")
        if ((oplus || hyperOs) && Edition.MODULE) add("system")
        if (themePack) add("pack")
        add("kind")
    }
    val pinned = LocalWindowInfo.current.containerDpSize.height >= PINNED_FROM
    Page(title = stringResource(R.string.icon_effects), onBack = nav.back, snackbar = snackbar, failures = EFFECTS) {
        if (pinned) stickyHeader(key = "look", contentType = "look") {
            Box(Modifier.background(pageColor()).padding(top = Spacing.Space200, bottom = Spacing.Space100)) { IconLook() }
        } else item(key = "look", contentType = "look") { IconLook(Modifier.padding(top = Spacing.Space200)) }
        item(contentType = "header") { GroupHeader(stringResource(R.string.section_order)) }
        item(contentType = "order") {
            Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
                stages.forEachIndexed { i, s ->
                    val stage = s.stage
                    val isDragged = i == dragging
                    key(stage) {
                    // (The list item's own dragged look: its colours, shape and elevation, m3 Lists › Reorder.)
                    val source = remember { MutableInteractionSource() }
                    LaunchedEffect(isDragged) {
                        if (!isDragged) return@LaunchedEffect
                        val start = DragInteraction.Start()
                        try {
                            source.emit(start)
                            awaitCancellation()
                        } finally {
                            source.tryEmit(DragInteraction.Stop(start))
                        }
                    }
                    SegmentedListItem(
                        verticalAlignment = listItemAlignment(),
                        onClick = {
                            stages[i] = s.copy(enabled = !s.enabled)
                            save()
                        },
                        shapes = ListItemDefaults.segmentedShapes(index = i, count = stages.size),
                        colors = segmentedColors(),
                        interactionSource = source,
                        modifier = Modifier
                            .switchRow(s.enabled)
                            .zIndex(if (isDragged) 1f else 0f)
                            .graphicsLayer { translationY = if (isDragged) offset else 0f }
                            .onSizeChanged { itemHeight = it.height }
                            // Keyboard: Ctrl + Up / Down moves the focused stage (drag and the a11y actions do the same).
                            .onPreviewKeyEvent { e ->
                                if (e.type != KeyEventType.KeyDown || !e.isCtrlPressed) return@onPreviewKeyEvent false
                                val to = when (e.key) {
                                    Key.DirectionUp -> i - 1
                                    Key.DirectionDown -> i + 1
                                    else -> return@onPreviewKeyEvent false
                                }
                                if (to !in stages.indices) return@onPreviewKeyEvent true
                                move(i, to)
                                save()
                                true
                            }
                            .semantics {
                                customActions = listOfNotNull(
                                    if (i > 0) CustomAccessibilityAction(moveUp) { move(i, i - 1); save(); true } else null,
                                    if (i < stages.lastIndex) CustomAccessibilityAction(moveDown) { move(i, i + 1); save(); true } else null,
                                )
                            },
                        leadingContent = {
                            // (Held anywhere in a 48 dp target, m3's smallest; it reaches into the space around the icon.)
                            Box(Modifier.size(20.dp), contentAlignment = Alignment.Center) { Box(
                                Modifier.requiredSize(Spacing.Space600).pointerInput(stage) {
                                    detectDragGestures(
                                        onDragStart = { dragging = stages.indexOfFirst { it.stage == stage }; offset = 0f },
                                        onDragEnd = { dragging = -1; offset = 0f; save() },
                                        onDragCancel = { dragging = -1; offset = 0f; save() },
                                    ) { change, delta ->
                                        change.consume()
                                        offset += delta.y
                                        val step = itemHeight + gapPx
                                        if (dragging >= 0 && step > 0) {
                                            if (offset > step / 2 && dragging < stages.lastIndex) {
                                                move(dragging, dragging + 1); dragging++; offset -= step
                                            } else if (offset < -step / 2 && dragging > 0) {
                                                move(dragging, dragging - 1); dragging--; offset += step
                                            }
                                        }
                                    }
                                },
                                contentAlignment = Alignment.Center,
                            ) { ListIcon(R.drawable.ic_drag_indicator) } }
                        },
                        trailingContent = { SettingSwitch(s.enabled) },
                    ) { Text(Labels.stage(ctx, s.stage)) }
                    }
                }
            }
        }

        group(globalScaleHeader, 1) { _, shapes ->
            ScaleItem(c.scale, scaleLabel, shapes) { s -> Store.update { it.copy(scale = Rules.clampScale(s)) } }
        }

        group(null, 1, id = "gen_mode") { _, shapes ->
            ChoiceRow(stringResource(R.string.section_gen_mode), shapes, GenMode.entries.map { it to Labels.genMode(ctx, it) }, c.genMode) { m ->
                Store.update { it.copy(genMode = m) }
            }
        }

        group(showHeader, iconRows.size, key = { iconRows[it] }, id = "scope") { i, shapes ->
            when (iconRows[i]) {
                "scope" -> ChoiceRow(
                    stringResource(R.string.themed_scope), shapes,
                    listOf(ThemedScope.HOME to stringResource(R.string.scope_home), ThemedScope.SYSTEM to stringResource(R.string.scope_system)),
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
                "fill" -> SettingItem(R.drawable.ic_zoom_in, stringResource(R.string.fill_shape), stringResource(R.string.fill_shape_summary), c.fillShape, shapes) { on ->
                    Store.update { it.copy(fillShape = on) }
                }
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
                // A library's icon for one phone's Contacts, Camera, Clock… also for this phone's app of that kind.
                else -> SettingItem(R.drawable.ic_apps, stringResource(R.string.same_kind), stringResource(R.string.same_kind_summary), c.sameKind, shapes) { on ->
                    Store.update { it.copy(sameKind = on) }
                }
            }
        }

        // (Only while something shown differs from the defaults: otherwise it would do nothing. A stage not listed here
        // is left out of the comparison: saving puts it last, where it changes nothing.)
        val atDefaults = c.chain.filter { it !in hidden } == Config.DEFAULT_CHAIN.filter { d -> hidden.none { it.stage == d.stage } } &&
            c.scale == 1f && c.genMode == GenMode.AUTO
        if (!atDefaults) group(null, 1) { _, shapes ->
            NavItem(R.drawable.ic_reset_settings, stringResource(R.string.reset_chain), null, shapes) {
                // At once, with Undo (m3 snackbar), instead of asking first.
                val before = Store.config
                Store.update { it.copy(chain = Config.DEFAULT_CHAIN, scale = 1f, genMode = GenMode.AUTO) }
                scope.launch {
                    snackbar.currentSnackbarData?.dismiss()
                    val r = snackbar.showSnackbar(resetText, actionLabel = undoText, duration = SnackbarDuration.Long)
                    if (r == SnackbarResult.ActionPerformed) {
                        Store.update { it.copy(chain = before.chain, scale = before.scale, genMode = before.genMode) }
                    }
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

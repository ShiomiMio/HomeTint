// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.ui

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.toArgb
import androidx.window.WindowSdkExtensions
import androidx.window.embedding.ActivityEmbeddingController
import androidx.window.embedding.ActivityFilter
import androidx.window.embedding.DividerAttributes
import androidx.window.embedding.EmbeddingAspectRatio
import androidx.window.embedding.RuleController
import androidx.window.embedding.SplitAttributes
import androidx.window.embedding.SplitController
import androidx.window.embedding.SplitInfo
import androidx.window.embedding.SplitPairFilter
import androidx.window.embedding.SplitPairRule
import androidx.window.embedding.SplitPlaceholderRule
import androidx.window.embedding.SplitRule
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowMetricsCalculator
import kotlinx.coroutines.CompletableDeferred
import moe.shiomi.hometint.app.NightMode
import moe.shiomi.hometint.app.Theming
import moe.shiomi.hometint.app.UiPrefs
import moe.shiomi.hometint.format.bestEffort

/**
 * List–detail on large screens (Material 3 canonical layout, through Android's activity embedding), as in NavTint: in
 * a window at least 840 dp wide (m3 expanded: a tablet, an unfolded foldable) the start page stands beside the page
 * opened from it (the apps list until another is opened), and the apps list beside an app's page. The list pane keeps
 * m3's fixed pane width (360 dp, 412 dp from 1200 dp) with the window's 24 dp margin and half the 24 dp space between
 * the panes; narrower windows (phones, also turned sideways) open pages over one another.
 */
internal object Embedding {
    /** The launcher icon's alias of MainActivity (the manifest's activity-alias; "hide launcher icon" disables it). */
    const val LAUNCHER_ENTRY = "moe.shiomi.hometint.app.ui.LauncherEntry"

    /** m3 expanded width: two panes from here. */
    private const val MIN_WIDTH_DP = 840
    /** Not on a phone turned sideways (a short window), whatever its width. */
    private const val MIN_SMALLEST_DP = 600

    const val MARGIN_DP = 24f
    const val SPACER_DP = 24f
    /** m3 navigation rail, collapsed: its container's width. */
    private const val RAIL_DP = 96f

    /**
     * The start page's splits (each rule's tag begins with it: two rules of one tag are refused, and all of them with
     * it), and the one of the apps list with an app's page.
     */
    private const val TAG_START = "start"
    private const val TAG_APPS = "apps"

    /** The space between the panes is the system's divider (no inner margins then, see [contentMargins]). */
    @Volatile var divider = false
        private set

    /** Done once the rules below are set. */
    val ready = CompletableDeferred<Unit>()

    /**
     * Sets the splits' rules: before the first page where two panes can show, beside it on a phone, whose start would
     * only wait for them (a foldable started folded has them long before it is unfolded).
     */
    fun setUp(app: Application) {
        fun run() = try { bestEffort { setRules(app) } } finally { ready.complete(Unit) }
        if (app.resources.configuration.smallestScreenWidthDp >= MIN_SMALLEST_DP) run() else Thread(::run, "HomeTintPanes").start()
    }

    // Each WindowManager extension call below is behind its own extension-level check (ext >= 2 / 6 / 7).
    @SuppressLint("RequiresWindowSdk")
    private fun setRules(app: Application) {
        val split = SplitController.getInstance(app)
        if (split.splitSupportStatus != SplitController.SplitSupportStatus.SPLIT_AVAILABLE) return
        fun c(cls: Class<*>) = ComponentName(app, cls)
        // The start page under both its names: opened from the launcher icon it runs as the alias
        // (Activity.getComponentName is LauncherEntry then), and the rules match by that name.
        val starts = listOf(c(MainActivity::class.java), ComponentName(app, LAUNCHER_ENTRY))
        fun pair(primaries: List<ComponentName>, secondary: Class<*>, tag: String) =
            SplitPairRule.Builder(primaries.map { SplitPairFilter(it, c(secondary), null) }.toSet())
            .setTag(tag)
            .setMinWidthDp(MIN_WIDTH_DP)
            .setMinSmallestWidthDp(MIN_SMALLEST_DP)
            .setMaxAspectRatioInPortrait(EmbeddingAspectRatio.ALWAYS_ALLOW)
            .setFinishPrimaryWithSecondary(SplitRule.FinishBehavior.NEVER)
            .setFinishSecondaryWithPrimary(SplitRule.FinishBehavior.ALWAYS)
            // Another page opened from the list takes the detail pane's place.
            .setClearTop(true)
            .build()
        val home = SplitPlaceholderRule.Builder(starts.map { ActivityFilter(it, null) }.toSet(), Intent(app, AppsActivity::class.java))
            .setTag(TAG_START)
            .setMinWidthDp(MIN_WIDTH_DP)
            .setMinSmallestWidthDp(MIN_SMALLEST_DP)
            .setMaxAspectRatioInPortrait(EmbeddingAspectRatio.ALWAYS_ALLOW)
            // Back from the detail pane beside the start page leaves the app, as from the start page alone.
            .setFinishPrimaryWithPlaceholder(SplitRule.FinishBehavior.ADJACENT)
            // Unlike NavTint's placeholder, this one is a list with its own detail (apps list | app page): it
            // stays when the window gets too narrow, or folding would drop it and back would skip it. One pane
            // then shows it over the start page, and back returns there.
            .setSticky(true)
            .build()
        // (Everything a top-level page opens: beside it, not over the navigation.)
        val pages = listOf(AppsActivity::class.java, ChainActivity::class.java, SchemesActivity::class.java, SettingsActivity::class.java, AboutActivity::class.java,
            AddLibraryActivity::class.java, LibraryDetailActivity::class.java, SystemThemesActivity::class.java,
            CreateLibraryActivity::class.java, ImportPreviewActivity::class.java, LibraryChangesActivity::class.java,
            PackEditActivity::class.java, UpdateActivity::class.java, AppDetailActivity::class.java,
            CommunityActivity::class.java, CommunityLibraryActivity::class.java, CommunityProfileActivity::class.java,
            CommunitySupportActivity::class.java, CreatorStatsActivity::class.java, CommunityAdminsActivity::class.java,
            ReviewListActivity::class.java, UploadActivity::class.java, WishesActivity::class.java, WishActivity::class.java,
            WishPoolActivity::class.java, FeedbackActivity::class.java, FeedbackWriteActivity::class.java, FeedbackInboxActivity::class.java)
        RuleController.getInstance(app).setRules(
            pages.map { pair(starts, it, "$TAG_START:${it.simpleName}") }.toSet() +
                pair(listOf(c(AppsActivity::class.java)), AppDetailActivity::class.java, TAG_APPS) + home,
        )
        // The list pane at m3's fixed width (with its margin and half the space between panes); at a separating
        // fold (a foldable half open, as a book) the panes meet at the fold instead, so neither runs across it.
        // Where the system draws one (WindowManager extensions 6, Android 15), the space between the panes is a
        // divider that can be dragged, also to one pane (m3 Layout: drag handles resize panes and collapse one),
        // in the page's colour.
        // Extension levels as lint names them: the calculator needs 2, the divider 6, dragging to one pane 7.
        val ext = runCatching { WindowSdkExtensions.getInstance().extensionVersion }.getOrDefault(0)
        if (ext >= 2) bestEffort {
            divider = ext >= 6
            split.setSplitAttributesCalculator { p ->
                if (!p.areDefaultConstraintsSatisfied) {
                    return@setSplitAttributesCalculator SplitAttributes.Builder().setSplitType(SplitAttributes.SplitType.SPLIT_TYPE_EXPAND).build()
                }
                val m = p.parentWindowMetrics
                val widthDp = m.bounds.width() / m.density
                // (The start page has the navigation rail in its pane, beside the list.)
                val list = (if (widthDp >= 1200f) 412f else 360f) + MARGIN_DP + SPACER_DP / 2f + (if (p.splitRuleTag?.startsWith(TAG_START) == true) RAIL_DP else 0f)
                val atFold = p.parentWindowLayoutInfo.displayFeatures.any {
                    it is FoldingFeature && it.isSeparating && it.orientation == FoldingFeature.Orientation.VERTICAL
                }
                SplitAttributes.Builder()
                    .setSplitType(if (atFold) SplitAttributes.SplitType.SPLIT_TYPE_HINGE else SplitAttributes.SplitType.ratio((list / widthDp).coerceIn(0.2f, 0.6f)))
                    .setLayoutDirection(SplitAttributes.LayoutDirection.LOCALE)
                    .apply {
                        if (divider) {
                            setDividerAttributes(
                                DividerAttributes.DraggableDividerAttributes.Builder()
                                    .setWidthDp(SPACER_DP.toInt())
                                    .setColor(pageColor(app, p.parentConfiguration))
                                    .apply { if (ext >= 7) setDraggingToFullscreenAllowed(true) }
                                    .build(),
                            )
                        }
                    }
                    .build()
            }
        }
    }

    /**
     * The page colour (Surface container) of the app's own scheme: the colour spec and style chosen in Settings can
     * differ from the system's, and the system's Surface container would then show as a band between the panes.
     */
    private fun pageColor(ctx: Context, parent: Configuration): Int {
        val dark = when (UiPrefs.night) {
            NightMode.SYSTEM -> (parent.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
            NightMode.LIGHT -> false
            NightMode.DARK -> true
        }
        return Theming.scheme(ctx, dark, UiPrefs.colorMode, UiPrefs.style).surfaceContainer.toArgb()
    }

    /** The theme changed in Settings: the divider takes the new page colour. */
    // [divider] is only set at extension level 6 and up (invalidating needs 3).
    @SuppressLint("RequiresWindowSdk")
    fun themeChanged(ctx: Context) {
        // Runs the attributes calculator again for the splits on screen.
        if (divider) bestEffort { ActivityEmbeddingController.getInstance(ctx).invalidateVisibleActivityStacks() }
    }

    /** Where an activity stands in a split. */
    enum class Pane { ALONE, LIST, DETAIL }

    /**
     * The pages open now, as "<task id>|<Dest.key>", for a list beside them to show its row for the open one as
     * selected. Per task: a page of this app open in another task (a library opened from Files) isn't beside it.
     */
    val open = mutableStateListOf<String>()

    fun openKey(task: Int, key: String) = "$task|$key"

    fun isOpen(task: Int, key: String) = openKey(task, key) in open

    /** The pane [a] is in, followed as splits come and go (unfolding, a page opened beside the list). */
    fun paneOf(a: Activity, infos: List<SplitInfo>): Pane {
        // The top split first (a list that was another one's detail pane stands in the new split's list pane).
        for (s in infos.asReversed()) {
            // Too narrow now (a foldable folded, a window resized): the split stays, expanded to one pane each.
            if (s.splitAttributes.splitType == SplitAttributes.SplitType.SPLIT_TYPE_EXPAND) continue
            if (s.primaryActivityStack.contains(a)) return Pane.LIST
            if (s.secondaryActivityStack.contains(a)) return Pane.DETAIL
        }
        return Pane.ALONE
    }

    /** [a] is in a split that meets at a fold (no divider space of ours between the panes then). */
    fun atHinge(a: Activity, infos: List<SplitInfo>): Boolean = infos.any {
        it.splitAttributes.splitType == SplitAttributes.SplitType.SPLIT_TYPE_HINGE &&
            (it.primaryActivityStack.contains(a) || it.secondaryActivityStack.contains(a))
    }

    /**
     * The pane before the first split report, so the first frame doesn't show a back button and single-pane margins
     * that go a moment later: an embedded page stands where it stood before it was recreated ([last], rotating or
     * folding), else it is a detail page, except the start page, which only ever lists.
     */
    fun initialPane(a: Activity, last: Pane?): Pane {
        val embedded = runCatching { ActivityEmbeddingController.getInstance(a).isActivityEmbedded(a) }.getOrDefault(false)
        // An embedded page stays in its container when the window gets too narrow for two panes (then expanded).
        val wide = runCatching {
            val m = WindowMetricsCalculator.getOrCreate().computeMaximumWindowMetrics(a)
            val w = m.bounds.width() / m.density
            val h = m.bounds.height() / m.density
            w >= MIN_WIDTH_DP && minOf(w, h) >= MIN_SMALLEST_DP
        }.getOrDefault(false)
        return when {
            !embedded || !wide -> Pane.ALONE
            last != null && last != Pane.ALONE -> last
            a is MainActivity -> Pane.LIST
            else -> Pane.DETAIL
        }
    }
}

/** Where a page stands: its pane, and whether the panes meet at a fold. */
internal data class PaneState(val pane: Embedding.Pane, val atHinge: Boolean = false)

/** The pane [activity] is in (see [Embedding]). */
@Composable
internal fun rememberPane(activity: Activity): State<PaneState> {
    // Kept across recreation: the apps list may stand in the list pane when the window turns (same as NavTint).
    var last by rememberSaveable { mutableStateOf<Embedding.Pane?>(null) }
    return produceState(PaneState(Embedding.initialPane(activity, last)), activity) {
        bestEffort {
            Embedding.ready.await()
            SplitController.getInstance(activity).splitInfoList(activity).collect {
                // A page being replaced (clearTop) leaves the split before its exit animation ends: it keeps its pane.
                if (activity.isFinishing) return@collect
                value = PaneState(Embedding.paneOf(activity, it), Embedding.atHinge(activity, it))
                last = value.pane
            }
        }
    }
}

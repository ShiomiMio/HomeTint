// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

// The activities' common base: theme, panes, keyboard shortcuts (Ctrl+F, Ctrl+Z) and snackbar hosts.
package moe.shiomi.hometint.app.ui

import android.content.res.Resources
import android.graphics.Color as AColor
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.SearchBarState
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import moe.shiomi.hometint.R
import moe.shiomi.hometint.app.NightMode
import moe.shiomi.hometint.app.UiPrefs
import moe.shiomi.hometint.app.data.Previews
import moe.shiomi.hometint.format.bestEffort
import kotlinx.coroutines.flow.MutableSharedFlow

/**
 * Ctrl+F, caught by each activity for its own pages: the search page on screen there opens its search (keyboard and
 * mouse use, adaptive app quality). Only consumed while a search page of that activity listens (pages left open
 * behind it, or in another window, don't open theirs).
 */
private val LocalSearchRequests = staticCompositionLocalOf { MutableSharedFlow<Unit>(extraBufferCapacity = 1) }

/** Opens [state] on Ctrl+F. */
@Composable
fun SearchShortcutEffect(state: SearchBarState) {
    val requests = LocalSearchRequests.current
    LaunchedEffect(state, requests) { requests.collect { state.animateToExpanded() } }
}

/** Every screen: edge-to-edge, Material 3 Expressive theme. */
abstract class ComposeActivity : ComponentActivity() {
    /** Bumped on every resume, so screens can re-read state that changed elsewhere. */
    private val resumes = androidx.compose.runtime.mutableIntStateOf(0)

    /** The page a list opens here (its row shows as selected beside it, see [Embedding]); null for stacked pages. */
    protected open val dest: Dest? get() = null
    private var openKey: String? = null

    override fun onResume() {
        super.onResume()
        resumes.intValue++
    }

    /** Snackbar hosts of the pages on screen here, for Ctrl+Z. */
    private val snackbars = mutableListOf<SnackbarHostState>()

    /** Ctrl+F for this activity's search pages. */
    private val searchRequests = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        if (event.action == android.view.KeyEvent.ACTION_DOWN && event.keyCode == android.view.KeyEvent.KEYCODE_F &&
            event.isCtrlPressed && searchRequests.subscriptionCount.value > 0
        ) {
            searchRequests.tryEmit(Unit)
            return true
        }
        // Ctrl+Z = the action of the snackbar showing (Undo), as adaptive app quality asks (Keyboard_Parity: "Ctrl-Z
        // for undo"); with no such snackbar the key goes on to the focused text field.
        if (event.action == android.view.KeyEvent.ACTION_DOWN && event.keyCode == android.view.KeyEvent.KEYCODE_Z &&
            event.isCtrlPressed && !event.isShiftPressed && !event.isAltPressed
        ) {
            // (Only an Undo: other actions, such as Share, aren't what Ctrl+Z means.)
            val undo = getString(R.string.undo)
            val data = snackbars.lastOrNull { it.currentSnackbarData?.visuals?.actionLabel == undo }?.currentSnackbarData
            if (data != null) {
                data.performAction()
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // (The page's colour behind it before its first frame: the manifest's theme goes by the phone's own mode.)
        windowTheme(UiPrefs.night)?.let(::setTheme)
        super.onCreate(savedInstanceState)
        val page = dest
        moe.shiomi.hometint.app.data.Previews.sync(this)
        openKey = page?.key?.let { Embedding.openKey(taskId, it) }?.also { Embedding.open.add(it) }
        setContent {
            val dark = isDark()
            val night = UiPrefs.night
            LaunchedEffect(night) { splashFollows(night) }
            DisposableEffect(dark) {
                val style = SystemBarStyle.auto(AColor.TRANSPARENT, AColor.TRANSPARENT) { dark }
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
                onDispose {}
            }
            val paneState by rememberPane(this)
            HomeTintTheme(dark) {
                CompositionLocalProvider(
                    LocalResumeCount provides resumes.intValue,
                    LocalPane provides paneState.pane,
                    LocalPaneAtHinge provides paneState.atHinge,
                    LocalTaskId provides taskId,
                    LocalListOpened provides (page != null),
                    LocalSnackbars provides snackbars,
                    LocalSearchRequests provides searchRequests,
                ) { Content() }
            }
        }
    }

    /**
     * The system draws the start screen, before the app runs, with the manifest's theme, so by the phone's own mode:
     * with Light or Dark chosen here it is told which theme to use from the next start on (it remembers it).
     */
    private fun splashFollows(night: NightMode) {
        if (splashNight == night) return
        splashNight = night
        bestEffort { splashScreen.setSplashScreenTheme(windowTheme(night) ?: Resources.ID_NULL) }
    }

    private companion object {
        /** What the system was last told in this process ([splashFollows]). */
        var splashNight: NightMode? = null

        /** The window theme for a mode chosen in Settings; null: the manifest's. */
        fun windowTheme(night: NightMode): Int? = when (night) {
            NightMode.SYSTEM -> null
            NightMode.LIGHT -> R.style.Theme_HomeTint_Light
            NightMode.DARK -> R.style.Theme_HomeTint_Dark
        }
    }

    override fun onDestroy() {
        openKey?.let { Embedding.open.remove(it) }
        super.onDestroy()
    }

    @Composable
    abstract fun Content()
}

/** The activity's snackbar hosts (see ComposeActivity.dispatchKeyEvent). */
private val LocalSnackbars = staticCompositionLocalOf<MutableList<SnackbarHostState>> { mutableListOf() }

/** Registers [host] for Ctrl+Z while it is on screen. */
@Composable
fun UndoShortcutEffect(host: SnackbarHostState) {
    val hosts = LocalSnackbars.current
    DisposableEffect(host, hosts) {
        hosts += host
        onDispose { hosts -= host }
    }
}

/** Number of times the activity has resumed: pages read it to refresh state that may have changed elsewhere. */
val LocalResumeCount = compositionLocalOf { 0 }

// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).

// Snackbar messages kept outside the page (UiTasks.messages), so an Undo survives the activity being made anew.
package moe.shiomi.hometint.app.ui

import android.os.SystemClock
import android.util.Log
import androidx.activity.compose.LocalActivity
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import kotlinx.coroutines.launch
import moe.shiomi.hometint.R
import moe.shiomi.hometint.app.data.UiTasks

/** How long a short message ([UiTasks.Message.long]) without an action waits for its page. */
private const val SHORT_MS = 60_000L

/** The key of [page]'s held messages: per task, so the same page in another window doesn't show them. */
@Composable
fun heldKey(page: String): String = "${LocalTaskId.current}/$page"

/**
 * Shows the message held for [key] in [host]: again after the activity was made anew (rotation, folding, dark mode),
 * until it was answered or timed out; dropped when the page is closed for good. [onAction]: the page's own handler for
 * messages with a tag, when their action is taken.
 */
@Composable
fun HeldMessages(key: String, host: SnackbarHostState, onAction: ((UiTasks.Message) -> Unit)? = null) {
    val m = UiTasks.messages[key]
    val resources = LocalResources.current
    val handler by rememberUpdatedState(onAction)
    LaunchedEffect(m) {
        if (m == null) return@LaunchedEffect
        // (A short word on something done, said while the page wasn't there: old news when it is opened much later.)
        if (!m.long && m.action == null && SystemClock.elapsedRealtime() - m.at > SHORT_MS) {
            if (UiTasks.messages[key] === m) UiTasks.messages.remove(key)
            return@LaunchedEffect
        }
        // (An Undo offered long ago is said without it: what it would bring back may be gone.)
        val stale = m.act != null && SystemClock.elapsedRealtime() - m.at > UiTasks.UNDO_MS
        val label = m.action?.takeUnless { stale }?.let(resources::getString)
        host.currentSnackbarData?.dismiss()
        val r = host.showSnackbar(m.text(resources), actionLabel = label, withDismissAction = m.dismissible || (stale && m.action != null),
            duration = if (m.long) SnackbarDuration.Long else SnackbarDuration.Short)
        // (Cancelled while shown, the activity being made anew, it stays for the next one.)
        if (UiTasks.messages[key] === m) UiTasks.messages.remove(key)
        if (r == SnackbarResult.ActionPerformed && label != null) {
            m.act?.let { act ->
                UiTasks.scope.launch {
                    // (An Undo writes files: with the storage full it fails, which must not end the app.)
                    runCatching { act() }.onFailure {
                        Log.w("HomeTint", "action failed", it)
                        if (m.action == R.string.undo) UiTasks.say(key, UiTasks.Message({ r -> r.getString(R.string.undo_failed) }, dismissible = true))
                    }
                }
            }
            handler?.invoke(m)
        }
    }
    val activity = LocalActivity.current
    DisposableEffect(key) {
        onDispose { if (activity?.isChangingConfigurations != true) UiTasks.messages.remove(key) }
    }
}

/** Opens the screen job [id] ended in (UiTasks.opens): now, or when the page shows again; [failed] when nothing can. */
@Composable
fun OpenHeld(id: String, failed: (Throwable) -> Unit) {
    val intent = UiTasks.opens[id] ?: return
    val ctx = LocalContext.current
    LaunchedEffect(intent) {
        // (Taken by the first page that shows it: the start page may be open in two windows.)
        if (UiTasks.opens.remove(id) != null) runCatching { ctx.startActivity(intent) }.onFailure(failed)
    }
}

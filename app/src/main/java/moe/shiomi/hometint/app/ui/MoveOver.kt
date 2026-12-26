// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.ui

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import moe.shiomi.hometint.app.MoveSettings
import moe.shiomi.hometint.app.data.UiTasks
import moe.shiomi.hometint.app.data.WorkJob

/**
 * Settings moving over to the other edition ([MoveSettings]), asked for on the start page or in Settings. Writing the
 * backup takes a few seconds with many libraries, so it runs outside the page (turning the phone meanwhile doesn't stop
 * it), and the page in front then opens the other edition with it ([OpensOtherEdition]).
 */
internal object MoveOver {
    private const val JOB = "move"

    /** The way into the other edition with the backup, and who hears when it can't be opened. */
    internal class Ready(val intent: Intent, val failed: (Throwable) -> Unit)

    internal var ready by mutableStateOf<Ready?>(null)

    val running get() = UiTasks.running.containsKey(JOB)

    /** Starts it, unless it runs already; [failed] hears why it didn't work, on the main thread. */
    fun start(ctx: Context, failed: (Throwable) -> Unit) {
        val app = ctx.applicationContext
        UiTasks.start(JOB, { WorkJob.during(app) { MoveSettings.intent(app) } }) { r ->
            r.onSuccess { ready = Ready(it, failed) }.onFailure(failed)
        }
    }
}

/**
 * Opens the other edition once [MoveOver] has the backup for it, while this page is in front: the system drops what an
 * app in the background starts, without a word, so it waits for the page's next resume.
 */
@Composable
internal fun OpensOtherEdition() {
    val ctx = LocalContext.current
    val resumed = LocalResumeCount.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val ready = MoveOver.ready
    LaunchedEffect(resumed, ready) {
        // (Taken by the first page that gets here: on a wide screen two are in front.)
        if (ready == null || MoveOver.ready !== ready || !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return@LaunchedEffect
        MoveOver.ready = null
        runCatching { ctx.startActivity(ready.intent) }.onFailure(ready.failed)
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

// Restarting what the module runs in: the launcher, or the whole phone when it is the system framework.
package moe.shiomi.hometint.app.ui

import android.content.Context
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.shiomi.hometint.R
import moe.shiomi.hometint.app.LauncherControl
import moe.shiomi.hometint.app.Root
import moe.shiomi.hometint.app.Xposed
import moe.shiomi.hometint.app.data.Failures
import moe.shiomi.hometint.app.data.UiTasks

/** The launcher's restart while it runs (UiTasks). */
private const val JOB_LAUNCHER = "restart_launcher"
private const val JOB_PHONE = "restart_phone"

/** Whether the launcher is being restarted. */
internal val launcherRestarting: Boolean get() = UiTasks.running.containsKey(JOB_LAUNCHER)

/**
 * Restarts the launcher; what became of it is said on the page: in its held message ([held]) when it went, else as a
 * failure of [page] with the reason and "Retry".
 */
internal fun restartLauncher(ctx: Context, page: String, held: String) {
    val app = ctx.applicationContext
    Failures.clear(page, JOB_LAUNCHER)
    UiTasks.start(JOB_LAUNCHER, { LauncherControl.restart(app) to LauncherControl.problem }) { r ->
        val (result, problem) = r.getOrElse { LauncherControl.Result.FAILED to it.message }
        if (result == LauncherControl.Result.FAILED) {
            Failures.show(Failures.Failure(page, JOB_LAUNCHER, { it.getString(R.string.restart_failed) }, problem, R.string.retry) { restartLauncher(app, page, held) })
            return@start
        }
        UiTasks.say(held, UiTasks.Message({ it.getString(R.string.restarting) }, long = false))
        // (The status follows the new launcher process once it has loaded the module.)
        UiTasks.scope.launch {
            repeat(3) {
                delay(1500)
                Xposed.changed()
            }
        }
    }
}

/** Puts away that the launcher couldn't be restarted ([page]'s failure) once it has been, by whatever means. */
internal suspend fun forgetFailedRestart(page: String) {
    if (launcherRestarting || Failures.shown.none { it.page == page && it.tag == JOB_LAUNCHER }) return
    if (withContext(Dispatchers.IO) { LauncherControl.restartedSince() } && !launcherRestarting) Failures.clear(page, JOB_LAUNCHER)
}

/** The app bar's restart button, while restarting is possible but nothing asks for it. */
@Composable
internal fun RestartButton(page: String, held: String) {
    val ctx = LocalContext.current
    val label = stringResource(R.string.restart_launcher)
    if (launcherRestarting) {
        // (As wide as the button it stands in for.)
        LoadingIndicator(Modifier.size(Spacing.Space600).semantics { contentDescription = label })
    } else {
        TooltipIconButton(R.drawable.ic_restart_alt, label, TooltipAnchorPosition.Below) { restartLauncher(ctx, page, held) }
    }
}

/** Asked before the phone restarts: what is open in other apps goes. */
@Composable
internal fun RestartPhoneDialog(page: String, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { IconRes(R.drawable.ic_restart_alt) },
        title = { Text(stringResource(R.string.restart_phone_title)) },
        text = { Text(stringResource(R.string.restart_phone_body)) },
        confirmButton = {
            TextButton(shapes = ButtonDefaults.shapes(), onClick = {
                onDismiss()
                restartPhone(page)
            }) { Text(stringResource(R.string.restart_phone)) }
        },
        dismissButton = { TextButton(shapes = ButtonDefaults.shapes(), onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) } },
    )
}

private fun restartPhone(page: String) {
    // (The system's own way down: services and apps are told, unlike `reboot`.)
    UiTasks.start(JOB_PHONE, { Root.run("svc power reboot") }) { r ->
        val problem = r.getOrNull()?.let { if (it.output == null) it.problem.orEmpty() else null } ?: r.exceptionOrNull()?.message ?: return@start
        Failures.show(Failures.Failure(page, JOB_PHONE, { it.getString(R.string.restart_phone_failed) }, problem))
    }
}

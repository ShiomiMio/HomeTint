// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import androidx.core.content.IntentCompat

/** The system installer's answers about an update of HomeTint itself (see [AppUpdates.install]). */
class AppUpdateReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        // (Samsung's Auto Blocker stops an app's update of itself without a dialog, and answers as if it were cancelled.)
        AppUpdates.autoBlocked = status != PackageInstaller.STATUS_SUCCESS && Launchers.autoBlocked(message)
        when (if (AppUpdates.autoBlocked) PackageInstaller.STATUS_FAILURE_BLOCKED else status) {
            // The system's confirmation (the first time also its "install unknown apps" setting): started by the update
            // page while it is in front.
            PackageInstaller.STATUS_PENDING_USER_ACTION ->
                AppUpdates.confirm = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)
            // (Installed: this process ends with it. Cancelled by the user: nothing to report.)
            PackageInstaller.STATUS_SUCCESS, PackageInstaller.STATUS_FAILURE_ABORTED -> AppUpdates.confirm = null
            else -> {
                AppUpdates.confirm = null
                AppUpdates.installFailed = message.ifEmpty { "status $status" }
            }
        }
    }
}

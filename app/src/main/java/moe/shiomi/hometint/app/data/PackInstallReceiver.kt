// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue

/** The system installer's answers about a pack being installed (see [IconPackExport.Installer]). */
class PackInstallReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val pkg = intent.getStringExtra(IconPackExport.Installer.EXTRA_PACKAGE) ?: return
        if (!PackNames.valid(pkg)) return
        val app = ctx.applicationContext
        val states = IconPackExport.Task.states
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        // (A session HomeTint gave up at start: the pack is made again, see IconPackExport.Task.interrupted.)
        if (IconPackExport.Task.interrupted.remove(intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1))) return
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            // The system's confirmation (and, the first time, its "install unknown apps" setting): started by the icon
            // pack page when it is in front (an app in the background may not start it).
            val confirm = androidx.core.content.IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java) ?: return
            states[pkg] = IconPackExport.State.Confirm(confirm)
            return
        }
        val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()
        val done = goAsync()
        Thread({
            try {
                // (commitPending and dropPending never throw; false: the record couldn't be saved, which the row says.)
                val saved = when (status) {
                    PackageInstaller.STATUS_SUCCESS -> IconPackExport.commitPending(app, pkg)
                    else -> IconPackExport.dropPending(app, pkg)
                }
                if (!saved && status == PackageInstaller.STATUS_SUCCESS) {
                    android.os.Handler(android.os.Looper.getMainLooper()).post {
                        states[pkg] = IconPackExport.State.Failed("installed, but its record couldn't be saved", false)
                    }
                }
                // A new pack the system didn't install has no row any more (its pending record is gone): the page says
                // why in its place.
                if (status != PackageInstaller.STATUS_SUCCESS && status != PackageInstaller.STATUS_FAILURE_ABORTED &&
                    IconPackExport.records(app).none { it.pkg == pkg }) {
                    android.os.Handler(android.os.Looper.getMainLooper()).post {
                        IconPackExport.Task.failed = pkg to message.ifEmpty { "status $status" }
                    }
                }
            } catch (t: Throwable) {
                android.util.Log.w(IconPackExport.TAG, "icon pack: installer result not handled", t)
            } finally {
                done.finish()
            }
        }, "HomeTintPackResult").start()
        when (status) {
            PackageInstaller.STATUS_SUCCESS -> {
                states[pkg] = IconPackExport.State.Done
                // Another pack may be waiting for its automatic update.
                IconPackExport.scheduleAuto()
            }
            // Cancelled by the user: nothing to report.
            PackageInstaller.STATUS_FAILURE_ABORTED -> states.remove(pkg)
            else -> {
                states[pkg] = IconPackExport.State.Failed(message, status == PackageInstaller.STATUS_FAILURE_CONFLICT ||
                    message.contains("INSTALL_FAILED_UPDATE_INCOMPATIBLE"))
            }
        }
    }
}

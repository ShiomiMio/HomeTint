// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import moe.shiomi.hometint.app.InstallAnswer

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
        val version = intent.getLongExtra(IconPackExport.Installer.EXTRA_VERSION, Long.MAX_VALUE)
        // An update made by itself that the system refused is said on the start page; one that went through ends that.
        val byItself = IconPackExport.Task.byItself.remove(pkg)
        val blocked = moe.shiomi.hometint.app.Launchers.autoBlocked(message)
        val cancelled = InstallAnswer.cancelled(status, message)
        val done = goAsync()
        Thread({
            try {
                // (commitPending and dropPending never throw; false: the record couldn't be saved, which the row says.)
                val update = status == PackageInstaller.STATUS_SUCCESS && IconPackExport.records(app).any { it.pkg == pkg && !it.neverInstalled }
                val otherIcons = update && IconPackExport.iconsChanged(app, pkg)
                val saved = when {
                    status == PackageInstaller.STATUS_SUCCESS || IconPackExport.arrived(app, pkg) -> IconPackExport.commitPending(app, pkg)
                    else -> IconPackExport.dropPending(app, pkg, refused = InstallAnswer.developerBlocked(intent))
                }
                if (status == PackageInstaller.STATUS_SUCCESS) Failures.solved(app, Failures.Job.PACK, pkg)
                else if (byItself && !cancelled) Failures.background(app, Failures.Job.PACK, pkg,
                    IconPackExport.records(app).firstOrNull { it.pkg == pkg }?.name ?: pkg, message.ifEmpty { "status $status" })
                // (vivo's and ColorOS' launchers keep showing the version they read until the pack is chosen again, One UI's
                // until its Theme Park theme is made again: the start page says so, when an icon here is another one.)
                if (otherIcons && moe.shiomi.hometint.app.Launchers.keepsOldPack(app, pkg, applied = moe.shiomi.hometint.app.Edition.MODULE || moe.shiomi.hometint.app.UiPrefs.guideDone(app)))
                    moe.shiomi.hometint.app.UiPrefs.setRepick(app, pkg)
                if (!saved && status == PackageInstaller.STATUS_SUCCESS) {
                    android.os.Handler(android.os.Looper.getMainLooper()).post {
                        states[pkg] = IconPackExport.State.Failed("installed, but its record couldn't be saved", false)
                    }
                }
                // One made when asked for: the start page says it too, where no row does.
                if (!byItself && status != PackageInstaller.STATUS_SUCCESS && !cancelled) {
                    android.os.Handler(android.os.Looper.getMainLooper()).post {
                        IconPackExport.Task.failed = IconPackExport.Task.Failure(pkg, message.ifEmpty { "status $status" }, row = true, autoBlocker = blocked)
                    }
                }
            } catch (t: Throwable) {
                android.util.Log.w(IconPackExport.TAG, "icon pack: installer result not handled", t)
            } finally {
                done.finish()
            }
        }, "HomeTintPackResult").start()
        // Another pack may be waiting for its automatic update.
        if (byItself || status == PackageInstaller.STATUS_SUCCESS) IconPackExport.scheduleAuto()
        when (status) {
            PackageInstaller.STATUS_SUCCESS -> states[pkg] = IconPackExport.State.Done
            // Cancelled by the user: nothing to report. (Refused by the system: said, see InstallAnswer.)
            PackageInstaller.STATUS_FAILURE_ABORTED ->
                if (cancelled) states.remove(pkg)
                else states[pkg] = IconPackExport.State.Failed(message, false, blocked, if (byItself) null else InstallAnswer.explanation(intent), version)
            else -> {
                val conflict = status == PackageInstaller.STATUS_FAILURE_CONFLICT || message.contains("INSTALL_FAILED_UPDATE_INCOMPATIBLE")
                states[pkg] = IconPackExport.State.Failed(message, conflict, !conflict && blocked, version = version)
            }
        }
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app

import android.content.Intent
import android.content.pm.PackageInstaller
import androidx.core.content.IntentCompat

/** What the system installer's answer to an install of HomeTint's means: a pack's (PackInstallReceiver) or its own update's. */
internal object InstallAnswer {
    /** PackageInstaller's extra (Android 16 QPR2 and later) with why the developer verification failed, and its value for a blocked developer. */
    private const val VERIFICATION_REASON = "android.content.pm.extra.DEVELOPER_VERIFICATION_FAILURE_REASON"
    private const val DEVELOPER_BLOCKED = 2

    /**
     * Whether the user cancelled the install that ended with [status] and [message]. STATUS_FAILURE_ABORTED says so, but
     * also stands for some the system refused: stopped by Samsung's Auto Blocker (Launchers.autoBlocked), by Xiaomi's system,
     * which refuses an install no one confirmed ("Permission denied"), or by a verifier (Play Protect) or Android's
     * developer verification, "INSTALL_FAILED_VERIFICATION_FAILURE: …". (In that one's own question the user can say no
     * too: "User denied proceeding with the pending verification.")
     */
    fun cancelled(status: Int, message: String): Boolean = status == PackageInstaller.STATUS_FAILURE_ABORTED && !Launchers.autoBlocked(message) &&
        "Permission denied" !in message && ("INSTALL_FAILED_VERIFICATION" !in message || "User denied" in message)

    /** Whether the developer verification blocks the key the app is signed with: trying again changes nothing. */
    fun developerBlocked(answer: Intent): Boolean = answer.getIntExtra(VERIFICATION_REASON, 0) == DEVELOPER_BLOCKED

    /** The system's screen explaining why it refused an install, for an app in front to start; null: it has none. */
    fun explanation(answer: Intent): Intent? = IntentCompat.getParcelableExtra(answer, Intent.EXTRA_INTENT, Intent::class.java)
}

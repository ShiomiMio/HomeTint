// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app

import android.content.pm.PackageInstaller.STATUS_FAILURE_ABORTED
import android.content.pm.PackageInstaller.STATUS_FAILURE_BLOCKED
import android.content.pm.PackageInstaller.STATUS_SUCCESS
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** An install the user cancelled is not said; one the system refused with the same status is. */
class InstallAnswerTest {
    @Test
    fun cancelledByTheUser() {
        assertTrue(InstallAnswer.cancelled(STATUS_FAILURE_ABORTED, "INSTALL_FAILED_ABORTED: User rejected permissions"))
        assertTrue(InstallAnswer.cancelled(STATUS_FAILURE_ABORTED, "INSTALL_FAILED_ABORTED: Session was abandoned"))
        assertTrue(InstallAnswer.cancelled(STATUS_FAILURE_ABORTED, ""))
        assertTrue(InstallAnswer.cancelled(STATUS_FAILURE_ABORTED, "INSTALL_FAILED_VERIFICATION_FAILURE: User denied proceeding with the pending verification."))
    }

    @Test
    fun refusedByTheSystem() {
        // (A verifier, Android's developer verification, Samsung's Auto Blocker, Xiaomi's installer.)
        assertFalse(InstallAnswer.cancelled(STATUS_FAILURE_ABORTED, "INSTALL_FAILED_VERIFICATION_FAILURE: Install not allowed"))
        assertFalse(InstallAnswer.cancelled(STATUS_FAILURE_ABORTED, "INSTALL_FAILED_VERIFICATION_TIMEOUT"))
        assertFalse(InstallAnswer.cancelled(STATUS_FAILURE_ABORTED, "INSTALL_FAILED_ABORTED: unknown source package"))
        assertFalse(InstallAnswer.cancelled(STATUS_FAILURE_ABORTED, "INSTALL_FAILED_ABORTED: Permission denied"))
        assertFalse(InstallAnswer.cancelled(STATUS_FAILURE_BLOCKED, "INSTALL_FAILED_ABORTED: User rejected permissions"))
        assertFalse(InstallAnswer.cancelled(STATUS_SUCCESS, "INSTALL_SUCCEEDED"))
    }
}

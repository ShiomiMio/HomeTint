// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.annotation.WorkerThread
import androidx.core.content.FileProvider
import java.io.File
import moe.shiomi.hometint.app.data.Backup

/**
 * Settings moving over to the other edition: a backup of everything (Backup), handed to the other edition's Settings,
 * which restores it with Undo. The way in there ([ENTRY]) only opens to apps signed with HomeTint's key (a signature
 * permission both editions declare), so no other app can replace settings this way. Icon packs stay with the edition
 * that made them (each signs its packs with a key of its own).
 */
object MoveSettings {
    /** The other edition's way in: an alias of its Settings, behind the signature permission. */
    const val ENTRY = "moe.shiomi.hometint.app.ui.MoveIn"

    /**
     * Opens the other edition's Settings with a fresh backup of this one's, readable by it alone. Throws
     * [SecurityException] when the app installed under the other edition's name isn't signed with HomeTint's key: it
     * gets no backup (the way in is only guarded by HomeTint's own manifest, not by whatever that app declares).
     */
    @WorkerThread
    fun intent(ctx: Context, progress: (Float) -> Unit = {}): Intent {
        if (!sameSigner(ctx)) throw SecurityException("${Edition.OTHER} isn't signed with HomeTint's key")
        // (In the folder FileProvider shares; replaced each time.)
        val dir = File(ctx.cacheDir, "shared/move").apply { deleteRecursively(); mkdirs() }
        val file = File(dir, "hometint-backup.zip")
        try {
            file.outputStream().use { Backup.export(it, progress) }
        } catch (t: Throwable) {
            file.delete()
            throw t
        }
        val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", file)
        return Intent(Intent.ACTION_VIEW).setComponent(ComponentName(Edition.OTHER, ENTRY))
            .setDataAndType(uri, "application/zip")
            // (The other edition already open: its Settings is brought up and gets this backup (onNewIntent). With
            // NEW_TASK alone the same link again would only bring its task to the front, delivering nothing.)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
    }

    /** The other edition is installed and signed with the same key as this one. */
    private fun sameSigner(ctx: Context): Boolean =
        runCatching { ctx.packageManager.checkSignatures(ctx.packageName, Edition.OTHER) == PackageManager.SIGNATURE_MATCH }.getOrDefault(false)
}

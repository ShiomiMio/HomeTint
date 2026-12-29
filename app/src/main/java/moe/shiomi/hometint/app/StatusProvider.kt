// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app

import android.annotation.SuppressLint
import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import androidx.core.net.toUri
import moe.shiomi.hometint.app.data.IconPackExport
import moe.shiomi.hometint.app.data.Store
import moe.shiomi.hometint.core.Keys

/**
 * adb diagnostics (shell or root): renders previews off-screen and reports what happened. And the launcher the module is
 * in tells of apps installed ([Keys.ASK_PUBLISH]).
 */
// (Registered by the LSPosed edition only, in src/lsposed/AndroidManifest.xml; the no-root edition leaves it out.)
@SuppressLint("Registered")
class StatusProvider : ContentProvider() {
    override fun onCreate() = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        val ctx = context ?: return null
        val uid = Binder.getCallingUid()
        if (method == Keys.ASK_PUBLISH) {
            if (!hooked(ctx.packageManager.getPackagesForUid(uid))) return null
            Store.appsChanged()
            // (Packs that update by themselves may have an icon for it too: in the job, as making one takes long.)
            if (IconPackExport.records(ctx).any { it.auto }) ctx.contentResolver.notifyChange(Keys.NEW_APPS_URI.toUri(), null)
            return Bundle()
        }
        if (uid != 0 && uid != android.os.Process.SHELL_UID) return null
        return when (method) {
            "selftest" -> Bundle().apply { putString("report", SelfTest.run(ctx, arg?.toIntOrNull() ?: 6)) }
            // Same text as Settings › Export log, written to cache/log.txt.
            "log" -> Bundle().apply {
                val f = java.io.File(ctx.cacheDir, "log.txt")
                f.outputStream().use { LogExport.write(ctx, it) }
                putString("report", f.path + " " + f.length())
            }
            // Republish with a new stamp: the launcher rebuilds its icons (timing shows in "log").
            "refresh" -> Bundle().apply {
                Store.refreshLauncher()
                putString("report", "refreshing")
            }
            else -> null
        }
    }

    /** Whether a launcher the module hooks is among [packages], a caller's. */
    internal fun hooked(packages: Array<out String>?): Boolean = packages.orEmpty().any { it in Keys.LAUNCHERS || it in Keys.PACK_LAUNCHERS }

    override fun query(u: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, s: String?, a: Array<out String>?) = 0
    override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<out String>?) = 0
}

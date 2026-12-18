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

/** adb diagnostics only (shell or root): renders previews off-screen and reports what happened. */
// (Registered by the LSPosed edition only, in src/lsposed/AndroidManifest.xml; the no-root edition leaves it out.)
@SuppressLint("Registered")
class StatusProvider : ContentProvider() {
    override fun onCreate() = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        val ctx = context ?: return null
        val uid = Binder.getCallingUid()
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
                moe.shiomi.hometint.app.data.Store.refreshLauncher()
                putString("report", "refreshing")
            }
            else -> null
        }
    }

    override fun query(u: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, s: String?, a: Array<out String>?) = 0
    override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<out String>?) = 0
}

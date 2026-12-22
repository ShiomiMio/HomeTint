// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.ui

import android.content.ClipData
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.core.content.IntentCompat

/**
 * A picture shared with HomeTint (a gallery, a browser): the app it is for is chosen, then its page takes the picture as
 * one picked there (what icon it is to be, cropping).
 */
class SharePictureActivity : ComposeActivity() {
    @Composable
    override fun Content() {
        // (Only a provider's picture: another app's file path, or this app's own files, are not read for whoever asks.)
        val picture = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
            ?.takeIf { it.scheme == "content" && it.authority?.startsWith(packageName) != true }
        if (picture == null) {
            LaunchedEffect(Unit) { finish() }
            return
        }
        AppsScreen(ActivityNav(this), pick = true, any = true) { component ->
            val next = Dest.AppDetail(component).intent(this).putExtra(AppDetailActivity.EXTRA_PICTURE, picture)
                .apply { clipData = ClipData.newRawUri(null, picture) }
            // (The right to read it is handed on with it; shared without one, the app's page says it can't be read.)
            runCatching { startActivity(Intent(next).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) }.onFailure { startActivity(next) }
            finish()
        }
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.ui

import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.content.pm.LauncherApps
import android.os.Bundle
import android.os.Process
import androidx.core.content.IntentCompat
import moe.shiomi.hometint.core.Keys

/**
 * "Change icon" in the home screen's menu (hook/LauncherMenu): opens the page of the app it was chosen for. Open to any
 * caller, as the launcher is another app: it only takes the name of an installed app, and changes nothing.
 */
class ChangeIconActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = if (intent.action != Keys.ACTION_CHANGE_ICON) null
        else IntentCompat.getParcelableExtra(intent, Intent.EXTRA_COMPONENT_NAME, ComponentName::class.java)
        val installed = app != null && runCatching {
            getSystemService(LauncherApps::class.java).getActivityList(app.packageName, Process.myUserHandle()).any { it.componentName == app }
        }.getOrDefault(false)
        if (app != null && installed) startActivity(Dest.AppDetail("${app.packageName}/${app.className}").intent(this))
        finish()
    }
}

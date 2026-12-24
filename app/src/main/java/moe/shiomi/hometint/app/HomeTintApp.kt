// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app

import android.app.Application
import moe.shiomi.hometint.app.data.AutoBackup
import moe.shiomi.hometint.app.data.Exports
import moe.shiomi.hometint.app.data.Failures
import moe.shiomi.hometint.app.data.IconPackExport
import moe.shiomi.hometint.app.data.LibraryUpdateJob
import moe.shiomi.hometint.app.data.PackRefreshJob
import moe.shiomi.hometint.app.data.Store
import moe.shiomi.hometint.app.ui.Embedding

class HomeTintApp : Application() {
    override fun onCreate() {
        super.onCreate()
        UiPrefs.load(this)
        AppUpdates.load(this)
        Store.init(this)
        Launchers.init(this)
        if (Edition.MODULE) Xposed.init()
        Embedding.setUp(this)
        IconPackExport.startAuto(this)
        PackRefreshJob.schedule(this)
        if (Edition.MODULE) moe.shiomi.hometint.app.data.HyperOsIconsJob.schedule(this)
        LibraryUpdateJob.schedule(this)
        AutoBackup.start(this)
        // (Before anything of this run writes there.)
        Exports.cleanUp(this)
        Failures.recover(this)
    }
}

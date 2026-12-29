// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app

import android.app.Application
import android.content.ComponentCallbacks2
import moe.shiomi.hometint.app.data.AutoBackup
import moe.shiomi.hometint.app.data.Exports
import moe.shiomi.hometint.app.data.Failures
import moe.shiomi.hometint.app.data.HyperOsIconsJob
import moe.shiomi.hometint.app.data.IconPackExport
import moe.shiomi.hometint.app.data.LibraryUpdateJob
import moe.shiomi.hometint.app.data.PackRefreshJob
import moe.shiomi.hometint.app.data.Previews
import moe.shiomi.hometint.app.data.Store
import moe.shiomi.hometint.app.ui.Embedding
import moe.shiomi.hometint.format.bestEffort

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
        // (Calls to the system's job service: nothing of the first page waits for them.)
        Thread({
            bestEffort { PackRefreshJob.schedule(this) }
            if (Edition.MODULE) bestEffort { HyperOsIconsJob.schedule(this) }
            bestEffort { LibraryUpdateJob.schedule(this) }
        }, "HomeTintJobs").start()
        AutoBackup.start(this)
        // (Before anything of this run writes there.)
        Exports.cleanUp(this)
        Failures.recover(this)
    }

    /** In the background for a while: its pictures are given back, and drawn again when a page shows them. */
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level < ComponentCallbacks2.TRIM_MEMORY_BACKGROUND) return
        Previews.trim()
        Store.trim()
    }
}

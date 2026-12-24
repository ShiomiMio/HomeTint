// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.util.Log
import java.util.concurrent.TimeUnit

/**
 * Once a day, with a network: the community catalogs libraries here come from are checked (each only re-sent when it
 * changed), libraries set to update by themselves are updated (LibraryUpdates), and the icon packs made from them
 * follow. What is found is shown on the start page and the libraries page the next time HomeTint opens; nothing is
 * shown outside it.
 */
class LibraryUpdateJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        Thread({
            try {
                if (LibraryUpdates.check(applicationContext, fetch = true) > 0) IconPackExport.updateStale(applicationContext)
            } catch (t: Throwable) {
                Log.w("HomeTint", "library update check failed", t)
            } finally {
                jobFinished(params, false)
            }
        }, "HomeTintLibraryJob").start()
        return true
    }

    /** Stopped by the system: the next period tries again. */
    override fun onStopJob(params: JobParameters): Boolean = false

    companion object {
        const val ID = 4202

        /**
         * On every start of HomeTint and after changes of the settings, while a library came from a community: kept by the
         * system across restarts (the period stays where it was).
         */
        fun schedule(ctx: Context) {
            val js = ctx.getSystemService(JobScheduler::class.java) ?: return
            if (Store.config.libraries.none { it.community != null }) {
                js.cancel(ID)
                return
            }
            if (js.getPendingJob(ID) != null) return
            // (A refused job only means no daily check: the community page still checks when it opens.)
            runCatching { js.schedule(
                JobInfo.Builder(ID, ComponentName(ctx, LibraryUpdateJob::class.java))
                    .setPeriodic(TimeUnit.DAYS.toMillis(1), TimeUnit.HOURS.toMillis(6))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setRequiresBatteryNotLow(true)
                    .setPersisted(true)
                    .build(),
            ) }.onFailure { Log.w("HomeTint", "library update check not scheduled", it) }
        }
    }
}

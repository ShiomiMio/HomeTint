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
 * follow. On a metered network (mobile data) only the check is made: the new versions are downloaded once there is
 * another one, by a job of its own ([UNMETERED]). What is found is shown on the start page and the libraries page the
 * next time HomeTint opens; nothing is shown outside it.
 */
class LibraryUpdateJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        Thread({
            var again = false
            try {
                val r = LibraryUpdates.check(applicationContext, fetch = true, background = true)
                if (r.installed > 0) IconPackExport.updateStale(applicationContext)
                // (Metered again before it got to them: the same job once more.)
                if (r.waiting > 0) {
                    if (params.jobId == UNMETERED) again = true else whenUnmetered(applicationContext)
                }
            } catch (t: Throwable) {
                Log.w("HomeTint", "library update check failed", t)
            } finally {
                jobFinished(params, again)
            }
        }, "HomeTintLibraryJob").start()
        return true
    }

    /** Stopped by the system: the next period tries again; the job for another network, which has none, is asked for anew. */
    override fun onStopJob(params: JobParameters): Boolean = params.jobId == UNMETERED

    companion object {
        const val ID = 4202

        /** Once: the downloads that wait for a network that isn't metered. */
        const val UNMETERED = 4209

        /**
         * On every start of HomeTint and after changes of the settings, while a library came from a community: kept by the
         * system across restarts (the period stays where it was).
         */
        fun schedule(ctx: Context) {
            val js = ctx.getSystemService(JobScheduler::class.java) ?: return
            if (Store.config.libraries.none { it.community != null }) {
                js.cancel(ID)
                js.cancel(UNMETERED)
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

        /** Checks again, and downloads what was found, on the next network that isn't metered. */
        internal fun whenUnmetered(ctx: Context) {
            val js = ctx.getSystemService(JobScheduler::class.java) ?: return
            if (js.getPendingJob(UNMETERED) != null) return
            // (A refused one: the next daily check asks again.)
            runCatching { js.schedule(
                JobInfo.Builder(UNMETERED, ComponentName(ctx, LibraryUpdateJob::class.java))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED)
                    .setRequiresBatteryNotLow(true)
                    .setPersisted(true)
                    .build(),
            ) }.onFailure { Log.w("HomeTint", "library downloads not scheduled", it) }
        }
    }
}

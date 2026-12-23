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
 * Keeps packs that update by themselves in step with the apps on the phone while HomeTint isn't open: an app installed
 * since gets its icon in them without opening HomeTint (the launcher only sees icon packs, so without this a new app
 * would wait for the next visit). A periodic job; it first asks the system cheaply whether any app was installed,
 * updated or removed since its last run, and only then compares the packs; a pack is made again (and checked by
 * PackGuard) only when its icons changed, and updates without asking as when HomeTint is open.
 */
class PackRefreshJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        Thread({
            try {
                IconPackExport.refreshInBackground(applicationContext)
                // (HyperOS: the theme's icons, for apps installed since and the day's calendar icons.)
                HyperOsIcons.syncNow(applicationContext)
                // (ColorOS: icon files it downloaded over HomeTint's.)
                SystemIcons.syncDaily(applicationContext)
                Failures.solved(applicationContext, Failures.Job.PACKS, "")
            } catch (t: Throwable) {
                Log.w("HomeTint", "icon pack refresh failed", t)
                Failures.background(applicationContext, Failures.Job.PACKS, "", "", t.said())
            } finally {
                jobFinished(params, false)
            }
        }, "HomeTintPackJob").start()
        return true
    }

    /** Stopped by the system: the next period tries again. */
    override fun onStopJob(params: JobParameters): Boolean = false

    companion object {
        const val ID = 4201

        /** Once, on every start of HomeTint: kept by the system across restarts (the period stays where it was). */
        fun schedule(ctx: Context) {
            val js = ctx.getSystemService(JobScheduler::class.java) ?: return
            if (js.getPendingJob(ID) != null) return
            js.schedule(
                JobInfo.Builder(ID, ComponentName(ctx, PackRefreshJob::class.java))
                    .setPeriodic(TimeUnit.HOURS.toMillis(1), TimeUnit.MINUTES.toMillis(30))
                    .setRequiresBatteryNotLow(true)
                    .setPersisted(true)
                    .build(),
            )
        }
    }
}

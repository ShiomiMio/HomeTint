// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import android.util.Log

/**
 * HyperOS: the theme's icons drawn again when the system colours or the dark-mode setting change while HomeTint isn't
 * open (HyperOsIcons; Monet icons take both). A job the system starts when one of those settings is written; it
 * schedules itself again each time, as such a job runs once. (New apps and the day come with PackRefreshJob.)
 */
class HyperOsIconsJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        Thread({
            try {
                HyperOsIcons.syncNow(applicationContext)
            } catch (t: Throwable) {
                Log.w("HomeTint", "hyperos icons job failed", t)
            } finally {
                schedule(applicationContext, again = true)
                jobFinished(params, false)
            }
        }, "HomeTintHyperOsJob").start()
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean = false

    companion object {
        private const val ID = 4203

        /** The settings Android writes for the wallpaper's colours and for dark mode. */
        private val SETTINGS = listOf("theme_customization_overlay_packages", "ui_night_mode")

        /** On HyperOS while the switch is on; [again]: from the job itself, which has just run. */
        fun schedule(ctx: Context, again: Boolean = false) {
            val js = ctx.getSystemService(JobScheduler::class.java) ?: return
            if (!HyperOsIcons.supported || !Store.config.systemIcons) {
                js.cancel(ID)
                return
            }
            if (!again && js.getPendingJob(ID) != null) return
            val b = JobInfo.Builder(ID, ComponentName(ctx, HyperOsIconsJob::class.java))
            for (s in SETTINGS) {
                b.addTriggerContentUri(JobInfo.TriggerContentUri(Settings.Secure.getUriFor(s), 0))
            }
            // (Colours come in several writes: drawn once they settle.)
            b.setTriggerContentUpdateDelay(5_000)
            js.schedule(b.build())
        }
    }
}

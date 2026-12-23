// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.net.Uri
import android.provider.Settings
import android.util.Log

/**
 * HyperOS: the theme's icons drawn again when the system colours or dark mode change while HomeTint isn't open
 * (HyperOsIcons: Monet icons take the colours, and the launcher shows one set of icons, the mode's). Jobs the system
 * starts when one of those settings is written; each schedules itself again, as such a job runs once. (New apps and
 * the day come with PackRefreshJob.)
 */
class HyperOsIconsJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        Thread({
            try {
                HyperOsIcons.syncNow(applicationContext)
            } catch (t: Throwable) {
                Log.w("HomeTint", "hyperos icons job failed", t)
            } finally {
                schedule(applicationContext, again = params.jobId)
                jobFinished(params, false)
            }
        }, "HomeTintHyperOsJob").start()
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean = false

    /** The settings a job waits for, and how long it lets them settle. */
    private class Trigger(val id: Int, val settings: List<Uri>, val delayMs: Long)

    companion object {
        private val TRIGGERS = listOf(
            // The wallpaper's colours: they come in several writes.
            Trigger(4203, listOf(Settings.Secure.getUriFor("theme_customization_overlay_packages")), 5_000),
            // Dark mode: turned on or off, by its schedule, and as Xiaomi records it.
            Trigger(
                4204,
                listOf(
                    Settings.Secure.getUriFor("ui_night_mode"), Settings.Secure.getUriFor("ui_night_mode_last_computed"),
                    Settings.System.getUriFor("dark_mode_enable"),
                ),
                500,
            ),
        )

        /** On HyperOS while the switch is on; [again]: the job that has just run, from itself. */
        fun schedule(ctx: Context, again: Int = 0) {
            val js = ctx.getSystemService(JobScheduler::class.java) ?: return
            for (t in TRIGGERS) {
                if (!HyperOsIcons.supported || !Store.config.systemIcons) {
                    js.cancel(t.id)
                    continue
                }
                if (t.id != again && js.getPendingJob(t.id) != null) continue
                val b = JobInfo.Builder(t.id, ComponentName(ctx, HyperOsIconsJob::class.java))
                for (s in t.settings) b.addTriggerContentUri(JobInfo.TriggerContentUri(s, 0))
                b.setTriggerContentUpdateDelay(t.delayMs)
                js.schedule(b.build())
            }
        }
    }
}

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
import androidx.core.net.toUri
import moe.shiomi.hometint.app.Edition
import moe.shiomi.hometint.app.Xposed
import moe.shiomi.hometint.core.Keys

/**
 * Keeps HomeTint's icons in step with the apps on the phone while it isn't open: an app installed since gets its icon
 * without opening HomeTint, from the module (the launcher is only given the icons of installed apps) and in the packs
 * that update by themselves. The module tells of a new app at once, by [NEW_APPS] where the system doesn't let the
 * launcher start HomeTint. The periodic job does the rest and what was missed (no job waits for a word over a restart of
 * the phone): seldom, as each run starts HomeTint's process. For the packs it first asks the system cheaply whether any
 * app was installed, updated or removed since its last run, and only then compares them; a pack is made again (and
 * checked by PackGuard) only when its icons changed, and updates without asking as when HomeTint is open. It ends itself
 * once there is nothing for it to do ([needed]).
 */
class PackRefreshJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        Thread({
            try {
                if (Edition.MODULE) {
                    // (The job may have started the process: LSPosed's service binds within its first seconds.)
                    while (Xposed.waiting()) Thread.sleep(100)
                    Store.publish(force = false)
                }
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
                val packs = IconPackExport.records(applicationContext) + IconPackExport.pending(applicationContext)
                // (HyperOS: the theme's icons may still have to be put back after the switch went off.)
                val left = Edition.MODULE && (HyperOsIcons.problem != null || HyperOsIcons.leftOver)
                if (!left && !needed(Store.config, packs.any { it.auto })) {
                    getSystemService(JobScheduler::class.java)?.run {
                        cancel(ID)
                        cancel(NEW_APPS)
                    }
                } else if (params.jobId == NEW_APPS) {
                    // (Such a job runs once. It did what the periodic one does, whose period starts anew: with HyperOS'
                    // icons each run of a day counts, see refreshPeriod.)
                    getSystemService(JobScheduler::class.java)?.let {
                        awaitNewApps(applicationContext, it)
                        startPeriod(applicationContext, it, HyperOsIconsJob.refreshPeriod(applicationContext))
                    }
                }
                jobFinished(params, false)
            }
        }, "HomeTintPackJob").start()
        return true
    }

    /** Stopped by the system: the next period tries again; a new app's icon doesn't wait for that. */
    override fun onStopJob(params: JobParameters): Boolean = params.jobId == NEW_APPS

    companion object {
        const val ID = 4201

        /** The job that waits for the module's word of a new app (Keys.NEW_APPS_URI). */
        const val NEW_APPS = 4208

        /** Apps restored or installed together are one run. */
        private const val TOGETHER_MS = 2_000L
        private const val AT_MOST_MS = 20_000L

        /**
         * Whether anything here follows the apps on the phone: a pack that updates by itself ([autoPack]) or, with the
         * [module], icons for apps that may come (an applied library's, an app's own) or the system's icon files.
         */
        internal fun needed(c: Config, autoPack: Boolean, module: Boolean = Edition.MODULE): Boolean =
            autoPack || module && (c.systemIcons || c.libraries.any { it.enabled } || c.rules.isNotEmpty() || c.colorRules.isNotEmpty())

        /**
         * On every start of HomeTint, and after changes of the settings as the job may have ended itself: kept by the
         * system across restarts (the period stays where it was).
         */
        fun schedule(ctx: Context) {
            val js = ctx.getSystemService(JobScheduler::class.java) ?: return
            if (Edition.MODULE && js.getPendingJob(NEW_APPS) == null) awaitNewApps(ctx, js)
            // (HyperOS: fewer, or they leave none for the jobs that follow dark mode.)
            val period = HyperOsIconsJob.refreshPeriod(ctx)
            if (js.getPendingJob(ID)?.intervalMillis != period) startPeriod(ctx, js, period)
        }

        /** The periodic job, its first [period] from now on. */
        internal fun startPeriod(ctx: Context, js: JobScheduler, period: Long) {
            js.schedule(
                JobInfo.Builder(ID, ComponentName(ctx, PackRefreshJob::class.java))
                    // (Anywhere in its second half: with other apps' jobs, while the phone is awake for them.)
                    .setPeriodic(period, period / 2)
                    .setRequiresBatteryNotLow(true)
                    .setPersisted(true)
                    .build(),
            )
        }

        /** The job that waits for the module's word of a new app, set (again). */
        internal fun awaitNewApps(ctx: Context, js: JobScheduler) {
            js.schedule(
                JobInfo.Builder(NEW_APPS, ComponentName(ctx, PackRefreshJob::class.java))
                    .addTriggerContentUri(JobInfo.TriggerContentUri(Keys.NEW_APPS_URI.toUri(), 0))
                    .setTriggerContentUpdateDelay(TOGETHER_MS)
                    .setTriggerContentMaxDelay(AT_MOST_MS)
                    .build(),
            )
        }
    }
}

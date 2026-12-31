// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.app.usage.UsageStatsManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.util.Log
import java.time.Duration
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit
import moe.shiomi.hometint.app.Edition

/**
 * HyperOS: the theme's icons drawn again when the system colours or dark mode change while HomeTint isn't open
 * (HyperOsIcons: Monet icons take the colours, and the launcher shows one set of icons, the mode's). Jobs the system
 * starts when one of those settings is written; each schedules itself again, as such a job runs once. After a restart
 * HyperOsBootReceiver starts one more, and with icons that show the day one runs after midnight. (New apps come with
 * PackRefreshJob.)
 */
class HyperOsIconsJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        Thread({
            try {
                HyperOsIcons.syncNow(applicationContext)
                // (Instead of a run of PackRefreshJob, seldom then: see refreshPeriod.)
                if (params.jobId == NEXT_DAY) IconPackExport.refreshInBackground(applicationContext)
            } catch (t: Throwable) {
                Log.w("HomeTint", "hyperos icons job failed", t)
            } finally {
                schedule(applicationContext, again = params.jobId)
                jobFinished(params, false)
            }
        }, "HomeTintHyperOsJob").start()
        return true
    }

    /** Stopped by the system before it was through: once more later, or the change it was started for would be missed. */
    override fun onStopJob(params: JobParameters): Boolean = true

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

        private const val AFTER_BOOT = 4205

        /** After midnight, for the icons that show the day; with the phone's first waking, not waking it. */
        private const val NEXT_DAY = 4207

        /** The first moments after a restart are left to the system and the launcher. */
        private const val AFTER_BOOT_MS = 5_000L

        /** On HyperOS while the switch is on; [again]: the job that has just run, from itself. */
        fun schedule(ctx: Context, again: Int = 0) {
            val js = ctx.getSystemService(JobScheduler::class.java) ?: return
            if (HyperOsIcons.supported) followBoot(ctx, Store.config.systemIcons)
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
            if (!HyperOsIcons.supported || !Store.config.systemIcons || !HyperOsIcons.dayIcons(ctx)) js.cancel(NEXT_DAY)
            else if (again == NEXT_DAY) nextDay(ctx, js)
            else followDays(ctx)
        }

        /** The icons were just written, or HomeTint starts: with some that show the day, NEXT_DAY waits for the next. */
        internal fun followDays(ctx: Context) {
            val js = ctx.getSystemService(JobScheduler::class.java) ?: return
            if (HyperOsIcons.dayIcons(ctx) && js.getPendingJob(NEXT_DAY) == null) nextDay(ctx, js)
        }

        private fun nextDay(ctx: Context, js: JobScheduler) {
            js.schedule(
                JobInfo.Builder(NEXT_DAY, ComponentName(ctx, HyperOsIconsJob::class.java)).setMinimumLatency(untilTomorrow(ZonedDateTime.now())).build(),
            )
        }

        /** Milliseconds from [now] to just after the next midnight there. */
        internal fun untilTomorrow(now: ZonedDateTime): Long =
            Duration.between(now, now.toLocalDate().plusDays(1).atStartOfDay(now.zone)).toMillis() + TimeUnit.MINUTES.toMillis(1)

        /** HyperOsBootReceiver is off in the manifest, and on only while it has something to do. */
        private fun followBoot(ctx: Context, on: Boolean) {
            val pm = ctx.packageManager
            val receiver = ComponentName(ctx, HyperOsBootReceiver::class.java)
            val want = if (on) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
            if (pm.getComponentEnabledSetting(receiver) != want) pm.setComponentEnabledSetting(receiver, want, PackageManager.DONT_KILL_APP)
        }

        /** The icons brought in step after a restart, in a job: drawing them takes longer than a receiver may. */
        internal fun afterBoot(ctx: Context) {
            if (!Edition.MODULE || !HyperOsIcons.supported || !Store.config.systemIcons) return
            ctx.getSystemService(JobScheduler::class.java)?.schedule(
                JobInfo.Builder(AFTER_BOOT, ComponentName(ctx, HyperOsIconsJob::class.java)).setMinimumLatency(AFTER_BOOT_MS).build(),
            )
        }

        /**
         * How often PackRefreshJob is to run. The longer an app isn't opened, the fewer jobs Android lets it start,
         * whether they find something to do or not (JobScheduler's quota, HyperOS 4: 8 in as many hours after a day,
         * 3 in a day after two): frequent ones would leave none for the jobs that follow dark mode and the colours. And
         * each starts HomeTint's process, mostly to find nothing: seldom, but on HyperOS, where the module tells of new
         * apps only (hook/SystemNewApps), not of updated ones, and without the module, not as seldom as elsewhere.
         */
        fun refreshPeriod(ctx: Context): Long = refreshPeriod(
            HyperOsIcons.supported && Store.config.systemIcons,
            HyperOsIcons.dayIcons(ctx),
            ctx.getSystemService(UsageStatsManager::class.java)?.appStandbyBucket ?: UsageStatsManager.STANDBY_BUCKET_ACTIVE,
        )

        /**
         * [refreshPeriod] with the icons written into the theme or not ([icons]), some of them showing the day ([days]:
         * NEXT_DAY then does the same each day, and two runs would leave too few), for an app in standby [bucket], with the
         * [module] or without.
         */
        internal fun refreshPeriod(icons: Boolean, days: Boolean, bucket: Int, module: Boolean = Edition.MODULE): Long =
            when {
                !icons -> TimeUnit.HOURS.toMillis(if (module) 6 else 3)
                bucket > UsageStatsManager.STANDBY_BUCKET_WORKING_SET -> TimeUnit.DAYS.toMillis(if (days) 7 else 1)
                else -> TimeUnit.HOURS.toMillis(3)
            }
    }
}

/**
 * HyperOS after a restart, while the switch is on: the icons written that waited for it (ThemeGuard's scope needs one),
 * or for dark mode and colours that changed since they were last. The start of HomeTint's process for this also sets
 * HyperOsIconsJob's jobs again, which a restart drops (one that waits for a setting can't be kept).
 */
class HyperOsBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) HyperOsIconsJob.afterBoot(context)
    }
}

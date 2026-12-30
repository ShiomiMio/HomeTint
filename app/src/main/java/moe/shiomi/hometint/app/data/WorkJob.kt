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
import moe.shiomi.hometint.format.bestEffort

/**
 * Keeps HomeTint running while a long piece of work the user started goes on (an import, an export, a restore: a minute
 * or two for a large library). Android freezes an app some ten seconds after it leaves the screen, and with it the
 * work, unless a job of it runs: this one, which does nothing itself, runs from the moment the first piece of work
 * starts until the last one ends. When the system stops it all the same, the work goes on as before, as long as the
 * app may run.
 */
class WorkJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean = synchronized(lock) {
        // (Ended before the system got to it: nothing to wait for.)
        if (held == 0) return false
        current = this to params
        true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        synchronized(lock) { current = null }
        return false
    }

    companion object {
        const val ID = 4206
        private val lock = Any()
        private var held = 0
        private var current: Pair<WorkJob, JobParameters>? = null

        /** Runs [work] with the app kept running until it is done. */
        inline fun <T> during(ctx: Context, work: () -> T): T {
            begin(ctx)
            try {
                return work()
            } finally {
                end(ctx)
            }
        }

        /** One more piece of work; [end] ends it. */
        fun begin(ctx: Context) {
            synchronized(lock) { if (held++ > 0) return }
            // (Expedited: started at once, also while the app is on its way to the background. Without quota for that it
            // runs as an ordinary job; a refused one only means the work waits while the app is frozen, as without it.)
            runCatching {
                val scheduler = ctx.getSystemService(JobScheduler::class.java) ?: return
                val job = ComponentName(ctx, WorkJob::class.java)
                if (scheduler.schedule(JobInfo.Builder(ID, job).setExpedited(true).build()) != JobScheduler.RESULT_SUCCESS)
                    scheduler.schedule(JobInfo.Builder(ID, job).build())
            }.onFailure { Log.w("HomeTint", "work not kept running", it) }
        }

        fun end(ctx: Context) {
            val running = synchronized(lock) {
                if (--held > 0) return
                current.also { current = null }
            }
            if (running != null) running.first.jobFinished(running.second, false)
            else bestEffort { ctx.getSystemService(JobScheduler::class.java)?.cancel(ID) }
        }
    }
}

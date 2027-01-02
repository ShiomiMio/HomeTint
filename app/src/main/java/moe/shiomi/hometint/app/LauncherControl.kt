// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app

import android.content.Context
import android.os.SystemClock
import android.util.Log
import androidx.annotation.WorkerThread
import androidx.core.content.edit
import io.github.libxposed.service.HookedTarget
import moe.shiomi.hometint.core.Keys

/** Restarts the system launcher. Its icon cache is left alone (ART+ icons would all have to be rebuilt). */
object LauncherControl {
    enum class Result { VIA_MODULE, VIA_ROOT, FAILED }

    private const val MODULE_WAIT_MS = 3000L

    /** Why the last [restart] failed, in the system's words; null after one that went. */
    @Volatile
    var problem: String? = null
        private set

    /**
     * Through the module in the launcher, no root needed (it exits, the system relaunches the launcher): asked
     * directly over the status bridge, which also reaches a launcher still running an older HomeTint (LSPosed holds
     * preferences back from it), else through LSPosed preferences. Root is the fallback; each route counts only once
     * the launcher process has actually gone. A route the module answered is never followed by another (the launcher
     * would restart twice): when it hasn't gone yet, the last look decides.
     */
    @WorkerThread
    fun restart(ctx: Context): Result {
        problem = null
        return attempt(ctx).also { if (it != Result.FAILED) problem = null else if (problem == null) problem = KEPT_RUNNING }
    }

    /** The launcher's process as the last [restart] found it, by LSPosed; null when the module wasn't in it. */
    @Volatile
    private var found: Int? = null

    /**
     * Whether the launcher, with the module in it, is another process than the last [restart] found, however that came
     * about (force-stopped in the system's settings, a late answer to HomeTint).
     */
    @WorkerThread
    fun restartedSince(): Boolean = anew(found, Xposed.status()?.target?.pid)

    /** ([now]: null while the module isn't in the launcher, or LSPosed can't say: not known to have restarted.) */
    internal fun anew(before: Int?, now: Int?): Boolean = now != null && now != before

    private const val KEPT_RUNNING = "the launcher kept running"

    @WorkerThread
    private fun attempt(ctx: Context): Result {
        // (The launcher is restarted through the module or root: neither is in the no-root edition.)
        if (!Edition.MODULE) return Result.FAILED
        val s = Xposed.service
        val target = Xposed.status()?.target
        found = target?.pid
        if (target != null && LauncherBridge.restart(ctx)) {
            return if (restarted(target.pid) || gone(target.pid)) Result.VIA_MODULE else Result.FAILED
        }
        if (s != null && target != null && target.state == HookedTarget.State.UP_TO_DATE) {
            val asked = runCatching {
                val prefs = s.getRemotePreferences(Keys.GROUP)
                // (Always above the last one, also when the clock was set back: the launcher restarts when it grows.)
                prefs.edit(commit = true) { putLong(Keys.RESTART, nextStamp(prefs.getLong(Keys.RESTART, 0), System.currentTimeMillis())) }
            }.isSuccess
            if (asked) return if (restarted(target.pid) || gone(target.pid)) Result.VIA_MODULE else Result.FAILED
        }
        return viaRoot(ctx, Launchers.current(ctx))
    }

    /**
     * Whether the start page's bar offers a restart: the module is [loaded] in the launcher, or HomeTint writes the
     * system's icon files ([systemIcons], done as root without it), and the page doesn't ask for one elsewhere ([asked]).
     * Not on HyperOS ([hyperOs]), whose launcher isn't the module's: there it is the phone that is restarted.
     */
    internal fun offered(loaded: Boolean, asked: Boolean, hyperOs: Boolean, systemIcons: Boolean): Boolean =
        !asked && !hyperOs && (loaded || systemIcons)

    /** A stamp the launcher sees as new: above [old] whatever the clock says, else [now]. */
    internal fun nextStamp(old: Long, now: Long): Long = maxOf(old + 1, now)

    /**
     * `am force-stop` as root (Root: output drained, wait bounded, the process ended on a timeout), counted only when
     * the launcher's process is another one afterwards (or there was none: it starts anew).
     */
    @WorkerThread
    private fun viaRoot(ctx: Context, pkg: String): Result {
        // (pkg is one of Keys.LAUNCHERS: fixed names, nothing for the shell to read into.)
        if (!moe.shiomi.hometint.format.Safe.isPackage(pkg)) return Result.FAILED
        // (ColorOS' launcher stands in where none the module hooks is installed: nothing would restart, and no process of
        // it before counts as one that starts anew.)
        if (!Launchers.installed(ctx, pkg)) {
            problem = "$pkg isn't installed"
            return Result.FAILED
        }
        val r = Root.run(
            "before=\$(pidof $pkg)\n" +
                "am force-stop $pkg || exit 1\n" +
                "after=\$(pidof $pkg)\n" +
                "if [ -z \"\$before\" ] || [ \"\$before\" != \"\$after\" ]; then echo restarted; fi",
            15_000,
        )
        if (r.output?.lineSequence()?.any { it.trim() == "restarted" } == true) return Result.VIA_ROOT
        problem = "su: " + (r.problem ?: KEPT_RUNNING)
        Log.w("HomeTint", "root restart failed: $problem")
        return Result.FAILED
    }

    /** Whether the launcher process [pid] went away within a few seconds (an unknown state, LSPosed not answering, isn't). */
    @WorkerThread
    private fun restarted(pid: Int): Boolean {
        val end = SystemClock.uptimeMillis() + MODULE_WAIT_MS
        while (SystemClock.uptimeMillis() < end) {
            Thread.sleep(200)
            if (gone(pid)) return true
        }
        return false
    }

    /** LSPosed says the launcher runs no more as [pid] (another process, or none); false when it can't say. */
    private fun gone(pid: Int): Boolean {
        val status = Xposed.status() ?: return false
        val now = status.target
        return now == null || now.pid != pid
    }
}

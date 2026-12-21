// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app

import android.os.Handler
import android.os.Looper
import io.github.libxposed.service.HookedTarget
import io.github.libxposed.service.XposedService
import io.github.libxposed.service.XposedServiceHelper
import java.util.concurrent.CopyOnWriteArraySet
import moe.shiomi.hometint.app.data.Store
import moe.shiomi.hometint.core.Keys

/** Connection to the LSPosed service (present only while the module is enabled in LSPosed). */
object Xposed {
    @Volatile
    var service: XposedService? = null
        private set

    private val listeners = CopyOnWriteArraySet<() -> Unit>()
    private val main = Handler(Looper.getMainLooper())

    /** Time left of the first [BIND_WAIT_MS] of this process, in which the service binds if the module is enabled. */
    private fun bindWaitLeft(): Long =
        (BIND_WAIT_MS - (android.os.SystemClock.elapsedRealtime() - android.os.Process.getStartElapsedRealtime())).coerceAtLeast(0)

    /**
     * True while the service may still bind: "not enabled" is only said once the wait is over, so an enabled module
     * never shows as inactive first. (Counted from the process start, as NavTint does.)
     */
    fun waiting(): Boolean = service == null && bindWaitLeft() > 0

    private const val BIND_WAIT_MS = 3000L

    fun init() {
        // Asked again once the wait is over, so the page settles on "not enabled" when nothing binds.
        main.postDelayed({ if (service == null) changed() }, bindWaitLeft())
        XposedServiceHelper.registerListener(object : XposedServiceHelper.OnServiceListener {
            override fun onServiceBind(s: XposedService) {
                service = s
                // (Timing for the log export, which carries the app's logcat on purpose.)
                @Suppress("LogConditional")
                android.util.Log.i("HomeTint", "framework service after " +
                    (android.os.SystemClock.elapsedRealtime() - android.os.Process.getStartElapsedRealtime()) + " ms")
                Store.onServiceBound()
                changed()
            }

            override fun onServiceDied(s: XposedService) {
                if (service === s) service = null
                changed()
            }
        })
    }

    fun observe(l: () -> Unit) {
        listeners += l
    }

    fun unobserve(l: () -> Unit) {
        listeners -= l
    }

    /** Compose observes this: bumped whenever the service, scope or launcher reports change. */
    val tick = androidx.compose.runtime.mutableIntStateOf(0)

    fun changed() {
        main.post {
            tick.intValue++
            listeners.forEach { it() }
        }
    }

    data class Status(
        val framework: String,
        val api: Int,
        val scoped: Boolean,
        val target: HookedTarget?,
    )

    /**
     * Snapshot of the service state; binder calls, so call off the main thread. Null only without a service (or once
     * it has died): a call the framework can't answer (an older API, a failed read) leaves that part unknown, so a
     * loaded module is never shown as not loaded.
     */
    fun status(): Status? {
        val s = service ?: return null
        val launcher = Launchers.current()
        fun <T> ask(call: () -> T): T? = try {
            call()
        } catch (_: android.os.DeadObjectException) {
            if (service === s) {
                service = null
                changed()
            }
            null
        } catch (_: Throwable) {
            null
        }
        val framework = ask { "${s.frameworkName} ${s.frameworkVersion}" }
        val api = ask { s.apiVersion }
        // (Not readable: taken as in the scope, so the page doesn't ask for what may be there; the launcher's own
        // answer then tells.)
        val scoped = ask { s.scope.contains(launcher) }
        val target = ask { s.runningTargets.firstOrNull { it.processName == launcher } }
        if (service !== s) return null
        return Status(framework = framework ?: "?", api = api ?: 0, scoped = scoped ?: true, target = target)
    }

    /** Asks LSPosed to add the launcher to the scope; [done] gets null once approved, else LSPosed's reason. */
    fun requestScope(packages: List<String> = listOf(Launchers.current()), done: (String?) -> Unit) {
        val s = service ?: return done("")
        try {
            s.requestScope(packages, object : XposedService.OnScopeEventListener {
                override fun onScopeRequestApproved(approved: List<String>) {
                    main.post { done(null); changed() }
                }

                override fun onScopeRequestFailed(message: String) {
                    main.post { done(message) }
                }
            })
        } catch (t: Throwable) {
            done(t.message.orEmpty())
        }
    }
}

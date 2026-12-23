// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app

import android.util.Log
import androidx.annotation.WorkerThread
import java.io.InputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import moe.shiomi.hometint.format.bestEffort

/**
 * Shell scripts run as root (`su`), for the few things outside this app's sandbox (ColorOS' icon files). After
 * NavTint's Privileged: the script goes in on stdin (no argument length limit), output and errors are drained while
 * it runs and the wait is bounded, so a stuck root prompt can't hang a thread. Callers only pass fixed text and
 * validated names.
 */
object Root {
    private const val TAG = "HomeTint"
    private const val MAX_OUTPUT = 1024 * 1024

    /** stdout when the script exited with 0, otherwise null and [problem] says why ([denied]: `su` refused or is missing). */
    class Result(val output: String?, val problem: String? = null, val denied: Boolean = false)

    @WorkerThread
    fun run(script: String, timeoutMs: Long = 30_000): Result {
        // (The no-root edition has no root code at all: R8 drops the rest there.)
        if (!Edition.MODULE) return Result(null, "no-root edition", denied = true)
        var last = Result(null, "su not found", denied = true)
        for (bin in arrayOf("su", "/system/bin/su")) {
            val p = try {
                ProcessBuilder(bin).start()
            } catch (t: Throwable) {
                continue
            }
            last = finish(p, script, timeoutMs)
            // It ran and said no or failed: asking the other binary would only ask again.
            return last
        }
        return last
    }

    private fun finish(p: Process, script: String, timeoutMs: Long): Result = runCatching {
        val out = StringBuilder()
        val err = StringBuilder()
        val outDone = drain(p.inputStream, out, MAX_OUTPUT)
        val errDone = drain(p.errorStream, err, 2048)
        bestEffort {
            p.outputStream.use { it.write((script + "\nexit\n").toByteArray()) }
        }
        if (!p.waitFor(timeoutMs, TimeUnit.MILLISECONDS)) {
            bestEffort { p.destroy() }
            Log.w(TAG, "su timed out")
            return@runCatching Result(null, "timed out")
        }
        outDone.await(2, TimeUnit.SECONDS)
        errDone.await(500, TimeUnit.MILLISECONDS)
        val code = p.exitValue()
        if (code == 0) return@runCatching Result(synchronized(out) { out.toString() })
        val first = synchronized(err) { err.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty() }.take(160)
        Log.w(TAG, "su exited $code: $first")
        // Root managers answer a refused request before running anything, with a "denied"/"permission" line and exit 1
        // (older ones) or 13, EACCES (Magisk's su).
        val denied = (code == 1 || code == 13) && synchronized(out) { out.isEmpty() } &&
            (first.contains("denied", true) || first.contains("permission", true) || first.contains("not allowed", true))
        Result(null, "exit $code" + if (first.isNotEmpty()) ": $first" else "", denied)
    }.getOrElse { t ->
        Log.w(TAG, "su failed", t)
        Result(null, t.message)
    }

    private fun drain(input: InputStream, into: StringBuilder, limit: Int): CountDownLatch {
        val done = CountDownLatch(1)
        thread(name = "HomeTintSu", isDaemon = true) {
            try {
                input.bufferedReader().use { r ->
                    val buf = CharArray(4096)
                    while (true) {
                        val n = r.read(buf)
                        if (n < 0) break
                        synchronized(into) { if (into.length < limit) into.append(buf, 0, minOf(n, limit - into.length)) }
                    }
                }
            } catch (_: Throwable) {
            } finally {
                done.countDown()
            }
        }
        return done
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.Future

/**
 * Work on thousands of pictures on several threads with only a few of them in memory at a time: a library of a few
 * thousand apps is hundreds of megabytes, more than an app's heap.
 */
internal object InOrder {
    /** Bytes of items ([run]'s weight) taken but not finished, at most, besides the one taken last. */
    private const val MAX_HELD = 24L shl 20

    /**
     * Each of [items] (taken one by one on this thread, only as far as there is room) given to [work] on another thread,
     * and its result to [take] on this thread, in the items' order. [weight]: the bytes an item holds on to. What [work]
     * throws is thrown here, and nothing more is taken. [threads]: how many work at once, besides this one.
     */
    fun <T, R> run(items: Sequence<T>, weight: (T) -> Int = { 0 }, work: (T) -> R, threads: Int = THREADS, take: (T, R) -> Unit) {
        val pool = Executors.newFixedThreadPool(threads)
        val waiting = ArrayDeque<Pair<T, Future<R>>>()
        var held = 0L
        fun next() {
            val (item, result) = waiting.removeFirst()
            val r = try {
                result.get()
            } catch (e: ExecutionException) {
                throw e.cause ?: e
            }
            held -= weight(item)
            take(item, r)
        }
        try {
            for (item in items) {
                while (waiting.isNotEmpty() && (waiting.size >= threads * AHEAD || held + weight(item) > MAX_HELD)) next()
                held += weight(item)
                waiting += item to pool.submit(Callable { work(item) })
            }
            while (waiting.isNotEmpty()) next()
        } finally {
            pool.shutdownNow()
        }
    }

    private val THREADS = Runtime.getRuntime().availableProcessors().coerceIn(2, 8)

    /** Items waiting for each thread. */
    private const val AHEAD = 4
}

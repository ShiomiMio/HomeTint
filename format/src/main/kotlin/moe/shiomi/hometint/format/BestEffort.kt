// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.format

import kotlin.coroutines.cancellation.CancellationException

/**
 * Runs [block] for its effect only and ignores whatever it throws: for steps whose failure changes nothing that
 * follows (closing, deleting a temporary file, an optional cleanup). Where the outcome matters, use `runCatching` and
 * read its result.
 *
 * A coroutine's cancellation is passed on, not ignored: [block] may suspend when it is called from a coroutine.
 */
inline fun bestEffort(block: () -> Unit) {
    try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Throwable) {
    }
}

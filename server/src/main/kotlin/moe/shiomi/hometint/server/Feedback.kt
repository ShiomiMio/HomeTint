// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.server

import moe.shiomi.hometint.format.str
import moe.shiomi.hometint.format.long
import moe.shiomi.hometint.format.obj

/**
 * Where a feedback is: [status] "" (open), "fixed" (in [version]), "declined", "removed" (by the library's author; its
 * writer still sees that), or "withdrawn" (by its writer, kept only while a report of it waits for an admin); since [changed].
 */
data class FeedbackState(val status: String = "", val version: String = "", val changed: Long = 0) {
    val open: Boolean get() = status.isEmpty()

    /** The state after the author's answer [action] at [now], [library] being the library's version. Null: no such answer. */
    fun answered(action: String, library: String, now: Long): FeedbackState? = when (action) {
        "fix" -> FeedbackState("fixed", library, now)
        "decline" -> FeedbackState("declined", "", now)
        "reopen" -> FeedbackState("", "", now)
        "delete" -> FeedbackState("removed", "", now)
        else -> null
    }

    fun json(): Map<String, Any?> = mapOf("status" to status, "version" to version, "changed" to changed)

    companion object {
        private val STATUSES = setOf("", "fixed", "declined", "removed", "withdrawn")

        fun of(m: Map<String, Any?>) = FeedbackState(m.str("status").takeIf { it in STATUSES }.orEmpty(), m.str("version"), m.long("changed"))
    }
}

/**
 * What user [userId] wrote about library [library]: a problem with its icon for an app ([app], its package, called [name]
 * on their phone; both "" when it is about no app in particular), or with the library as a whole. [version]: the library's
 * then. [before]: how it was before the author's last answer, to undo that. Its author reads the [text], never who wrote it.
 */
data class Feedback(
    val id: String, val library: String, val userId: Long, val text: String, val app: String, val name: String, val version: String, val at: Long,
    val state: FeedbackState = FeedbackState(), val before: FeedbackState? = null,
) {
    fun json(): Map<String, Any?> = linkedMapOf<String, Any?>("id" to id, "library" to library, "user" to userId, "text" to text, "at" to at,
        "version" to version, "state" to state.json()).apply {
        if (app.isNotEmpty()) putAll(mapOf("app" to app, "name" to name))
        before?.let { put("before", it.json()) }
    }

    companion object {
        /** The longest text; an app's longest name. */
        const val TEXT_MAX = 1000
        const val NAME_MAX = 60

        fun of(m: Map<String, Any?>) = Feedback(m.str("id"), m.str("library"), m.long("user"), m.str("text"), m.str("app"), m.str("name"), m.str("version"), m.long("at"),
            FeedbackState.of(m.obj("state").orEmpty()), m.obj("before")?.let(FeedbackState::of))
    }
}

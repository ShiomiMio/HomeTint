// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import android.content.Intent
import android.content.res.Resources
import android.os.SystemClock
import androidx.compose.runtime.mutableStateMapOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Work a page starts that outlives the page, and what the page says about it afterwards. Turning the phone, folding it
 * or switching dark mode makes an activity anew (only locale and layout direction are handled in place,
 * AndroidManifest.xml), which cancels the page's own coroutines: the work here goes on, and its message waits until a
 * page with that key shows it (ui/Held.kt).
 */
object UiTasks {
    /** Main-thread coroutines outside any page. */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /**
     * An Undo older than this is said without its action: the files it would bring back are only kept for a while
     * (Store.keepFilesForUndo, five minutes).
     */
    const val UNDO_MS = 4 * 60_000L

    /**
     * A snackbar message for a page: [text] in the page's language, an action labelled [action] (a string resource, such
     * as R.string.undo) that runs [act] outside the page, and/or the page's own handler with [tag] and [data] (for
     * state only the page holds). [long]: shown for the long time; [dismissible]: with a close button.
     */
    class Message(
        val text: (Resources) -> String,
        val action: Int? = null,
        val act: (suspend () -> Unit)? = null,
        val tag: String? = null,
        val data: Any? = null,
        val long: Boolean = true,
        val dismissible: Boolean = false,
    ) {
        val at = SystemClock.elapsedRealtime()
    }

    /**
     * The message waiting for each page (by key, ui/Held.kt's heldKey): kept until it was answered or timed out, or the
     * page was closed for good; a newer one replaces it, but for one without an action when this one has one ([say]).
     */
    val messages = mutableStateMapOf<String, Message>()

    /** What each page says once its message with an action is over. */
    private val next = HashMap<String, Message>()

    /**
     * Has the page [key] say [m]: at once, or, when it only tells something and the message there offers an action
     * (an Undo), after that one: work that ends meanwhile must not take the offer away. On the main thread.
     */
    fun say(key: String, m: Message) {
        if (m.action == null && messages[key]?.action != null) {
            next[key] = m
        } else {
            next.remove(key)
            messages[key] = m
        }
    }

    /** Message [m] of the page [key] is over: the one waiting for it follows. */
    fun said(key: String, m: Message) {
        if (messages[key] !== m) return
        val n = next.remove(key)
        if (n != null) messages[key] = n else messages.remove(key)
    }

    /** The page [key] was closed for good: nothing is left to say there. */
    fun forget(key: String) {
        next.remove(key)
        messages.remove(key)
    }

    /** How far a job is: its [step] (what it is doing) and [fraction] done (negative: not measured). */
    data class Progress(val step: Int = 0, val fraction: Float = -1f)

    /**
     * The screen a job ended in, by the job's id: a page that starts such jobs opens it once it shows (ui/Held.kt's
     * OpenHeld), as an app in the background may open none.
     */
    val opens = mutableStateMapOf<String, Intent>()

    /** The jobs running, by id ("settings", "upload:<library>"). */
    val running = mutableStateMapOf<String, Progress>()

    /**
     * Runs [work] on a background thread outside any page, one job per [id] at a time (false: one is running). [work]
     * reports how far it is; [then] gets the outcome on the main thread. Started on the main thread.
     */
    fun <T> start(id: String, work: (report: (Progress) -> Unit) -> T, then: (Result<T>) -> Unit): Boolean {
        if (running.containsKey(id)) return false
        running[id] = Progress()
        scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { work { p -> if (running[id] != p) running[id] = p } } }
            running.remove(id)
            then(r)
        }
        return true
    }
}

/**
 * The password for the author's key while the system's file picker is open to save it (ui/PackGroups.kt): outside
 * the page, so turning the phone meanwhile doesn't lose it. Taken once; the array is the caller's to wipe.
 */
object PendingKeyExport {
    private var password: CharArray? = null

    @Synchronized
    fun put(p: CharArray) {
        password?.fill('\u0000')
        password = p
    }

    @Synchronized
    fun take(): CharArray? = password.also { password = null }
}

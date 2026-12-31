// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).

// What the forms for icon packs and libraries have in common: what was typed is kept when they are left (data/Drafts.kt).
package moe.shiomi.hometint.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import java.util.UUID
import moe.shiomi.hometint.R
import moe.shiomi.hometint.app.data.Drafts
import moe.shiomi.hometint.app.data.UiTasks

/** The held message of a form filled in from its draft: its Undo has the form as it starts without one. */
internal const val TAG_DRAFT = "draft"

/** The [heldKey] of form [page] opened this once: the one closed just before, still going, takes only its own message with it. */
@Composable
internal fun heldFormKey(page: String): String = heldKey(page + "/" + rememberSaveable { UUID.randomUUID().toString() })

/**
 * The form's draft as [read] finds it when the form is opened, which is said under [held] ([TAG_DRAFT]); null without
 * one, and when the page is only made anew, as by a rotation: its fields have what they had.
 */
@Composable
internal fun <T : Any> rememberDraft(held: String, read: () -> T?): T? {
    var opened by rememberSaveable { mutableStateOf(false) }
    val draft = remember { if (opened) null else read() }
    LaunchedEffect(Unit) {
        if (opened) return@LaunchedEffect
        opened = true
        if (draft != null) UiTasks.say(held, UiTasks.Message({ it.getString(R.string.draft_restored) }, action = R.string.undo, tag = TAG_DRAFT))
    }
    return draft
}

/**
 * Keeps what form [key] holds ([typed]: what Drafts.changed gives) as its draft whenever the page is left: closed,
 * covered by another page, HomeTint in the background. [state]: what its record said when it was opened. Only when that
 * changed since the form was opened or last kept: a page still being closed after the form was opened again, or the same
 * form in another window, doesn't write over what was typed there. ([key] null: none is kept.) What it returns is called
 * when something is made of the form, for what is to be told how that ended (Drafts.making).
 */
@Composable
internal fun rememberDraftKeeper(key: String?, state: String, typed: () -> String?): () -> (Boolean) -> Unit {
    val ctx = LocalContext.current
    var kept by rememberSaveable { mutableStateOf(typed()) }
    val current by rememberUpdatedState(typed)
    val keep = remember(key, state) {
        {
            val now = current()
            if (key != null && now != kept) {
                kept = now
                Drafts.keep(ctx, key, state, now)
            }
        }
    }
    // (As soon as it is left, not only once it has stopped: the form may be open again by then.)
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { keep() }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { keep() }
    return {
        keep()
        if (key == null) ({}) else Drafts.making(ctx, key, state, kept)
    }
}

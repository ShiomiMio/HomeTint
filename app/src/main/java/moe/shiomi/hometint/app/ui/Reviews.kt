// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)

package moe.shiomi.hometint.app.ui

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenuGroup
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenuPopup
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItemShapes
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.SmallExtendedFloatingActionButton
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.shiomi.hometint.R
import moe.shiomi.hometint.app.CommunityFeature
import moe.shiomi.hometint.app.data.Community
import moe.shiomi.hometint.app.data.RatingPrompt
import moe.shiomi.hometint.app.data.Store
import moe.shiomi.hometint.format.RatingLevel
import moe.shiomi.hometint.format.Safe
import moe.shiomi.hometint.format.bestEffort

/** What a review can be reported for (as the server takes them). */
internal val REVIEW_REASONS = listOf(
    "spam" to R.string.reason_spam,
    "inappropriate" to R.string.reason_inappropriate,
    "other" to R.string.reason_other,
)

/**
 * A title next to a name: the site owner's or an administrator's (m3 has no badge with words for this; a label on a
 * tonal container, as [StatusLabel], with the title's symbol). The owner's on primary container, an admin's on secondary
 * container, so the two read apart.
 */
@Composable
fun RoleLabel(role: String?) {
    if (role == null) return
    val c = MaterialTheme.colorScheme
    val owner = role == "owner"
    androidx.compose.material3.Surface(shape = MaterialTheme.shapes.small, color = if (owner) c.primaryContainer else c.secondaryContainer,
        contentColor = if (owner) c.onPrimaryContainer else c.onSecondaryContainer) {
        Row(Modifier.padding(horizontal = Spacing.Space100, vertical = Spacing.Space25), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.Space50)) {
            Icon(painterResource(if (owner) R.drawable.ic_crown else R.drawable.ic_shield_person), contentDescription = null,
                modifier = Modifier.size(Spacing.Space200))
            Text(stringResource(if (owner) R.string.role_owner else R.string.role_admin), style = MaterialTheme.typography.labelMedium)
        }
    }
}

/** A library's community page: its figures, its uploader, the user's own review, and the reviews with words. */
class CommunityLibraryActivity : ComposeActivity() {
    @Composable
    override fun Content() = CommunityFeature.Page(this) {
        CommunityLibraryScreen(ActivityNav(this), intent.getStringExtra(EXTRA_SOURCE), intent.getStringExtra(EXTRA_ID).orEmpty(),
            intent.getStringExtra(EXTRA_NAME), intent.getBooleanExtra(EXTRA_COMPOSE, false))
    }

    companion object {
        const val EXTRA_SOURCE = "source"
        const val EXTRA_ID = "id"
        const val EXTRA_NAME = "name"
        private const val EXTRA_COMPOSE = "compose"

        /** Library [id] at [source] (the current source when null); [compose]: the rating dialog opens at once. */
        fun open(ctx: Context, id: String, source: String? = null, name: String? = null, compose: Boolean = false) =
            ctx.startActivity(Intent(ctx, CommunityLibraryActivity::class.java).putExtra(EXTRA_ID, id).putExtra(EXTRA_SOURCE, source)
                .putExtra(EXTRA_NAME, name).putExtra(EXTRA_COMPOSE, compose))
    }
}

/** The reviews of the user's own libraries ([received]), or the reviews they wrote. */
class ReviewListActivity : ComposeActivity() {
    @Composable
    override fun Content() = CommunityFeature.Page(this) { ReviewListScreen(ActivityNav(this), intent.getBooleanExtra(EXTRA_RECEIVED, true)) }

    companion object {
        private const val EXTRA_RECEIVED = "received"
        fun open(ctx: Context, received: Boolean) = ctx.startActivity(Intent(ctx, ReviewListActivity::class.java).putExtra(EXTRA_RECEIVED, received))
    }
}

private fun date(ms: Long) = java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM).format(java.util.Date(ms))

/**
 * One review: who wrote it (their picture, or the person symbol for an anonymous one) and their title, the rating and when, the
 * words, the library author's answer under them. [library]: the library's name, in lists across libraries. Its actions
 * (report, answer…) in a menu at the end.
 */
@Composable
private fun ReviewItem(
    r: Community.Review, source: String, shapes: ListItemShapes, library: String? = null,
    actions: List<Triple<Int, Int, () -> Unit>> = emptyList(), onClick: (() -> Unit)? = null,
) {
    val c = MaterialTheme.colorScheme
    val who = r.who ?: stringResource(R.string.review_anonymous)
    val rating = stringResource(if (r.up) R.string.review_up else R.string.review_down)
    val leading = @Composable {
        if (r.who != null) CommunityAvatar(who, r.avatar, LIST_AVATAR, source = source)
        else AnonymousAvatar(LIST_AVATAR)
    }
    val supporting = @Composable {
        Column(verticalArrangement = Arrangement.spacedBy(Spacing.Space50)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.Space50)) {
                Icon(painterResource(if (r.up) R.drawable.ic_thumb_up_fill else R.drawable.ic_thumb_down_fill), contentDescription = null,
                    tint = if (r.up) c.primary else c.onSurfaceVariant, modifier = Modifier.size(Spacing.Space200))
                Text(rating)
            }
            if (library != null) Text(who)
            if (r.text.isNotEmpty()) Text(r.text, color = c.onSurface)
            val labels = buildList {
                // (Anonymous, yet named here: to its writer, and to admins, who see who wrote it.)
                if (r.anonymous && (r.mine || r.who != null)) add(Triple(R.string.review_anonymous_label, c.secondaryContainer, c.onSecondaryContainer))
                if (r.removed) add(Triple(R.string.review_removed, c.errorContainer, c.onErrorContainer))
                else if (r.hidden) add(Triple(R.string.community_hidden, c.errorContainer, c.onErrorContainer))
                if (r.new) add(Triple(R.string.review_new, c.primaryContainer, c.onPrimaryContainer))
                if (r.newReply) add(Triple(R.string.review_new_reply, c.primaryContainer, c.onPrimaryContainer))
            }
            if (labels.isNotEmpty() || r.role != null) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.Space50), verticalArrangement = Arrangement.spacedBy(Spacing.Space50)) {
                    RoleLabel(r.role)
                    labels.forEach { (label, container, content) -> StatusLabel(stringResource(label), container, content) }
                }
            }
            r.reply?.let { a ->
                // The author's answer, under the review (a label in the primary colour, as a group header names what follows).
                Column(Modifier.padding(top = Spacing.Space100), verticalArrangement = Arrangement.spacedBy(Spacing.Space25)) {
                    Text(stringResource(R.string.review_reply_label), style = MaterialTheme.typography.labelLarge, color = c.primary)
                    Text(date(if (a.edited > 0) a.edited else a.at))
                    Text(a.text, color = c.onSurface)
                    if (a.removed || a.hidden) StatusLabel(stringResource(if (a.removed) R.string.review_reply_removed else R.string.review_reply_hidden),
                        c.errorContainer, c.onErrorContainer)
                }
            }
        }
    }
    val day = if (r.edited > 0) stringResource(R.string.review_edited, shortDay(LocalContext.current, r.edited)) else shortDay(LocalContext.current, r.at)
    val trailing = trailing(day, if (actions.isEmpty()) null else ({ ActionsMenu(actions) }))
    if (onClick != null) {
        SegmentedListItem(onClick = onClick, shapes = shapes, colors = segmentedColors(), leadingContent = leading, supportingContent = supporting,
            trailingContent = trailing) { Text(library ?: who) }
    } else {
        SegmentedListItem(shapes = shapes, colors = segmentedColors(), leadingContent = leading, supportingContent = supporting,
            trailingContent = trailing) { Text(library ?: who) }
    }
}

/** An item's actions behind "More choices": an Expressive menu, as on the library pages. */
@Composable
internal fun ActionsMenu(actions: List<Triple<Int, Int, () -> Unit>>, enabled: Boolean = true) {
    Box {
        var menu by remember { mutableStateOf(false) }
        TooltipIconButton(R.drawable.ic_more_vert, stringResource(R.string.more_choices), enabled = enabled) { menu = true }
        DropdownMenuPopup(expanded = menu, onDismissRequest = { menu = false }) {
            DropdownMenuGroup(shapes = MenuDefaults.groupShape(0, 1)) {
                actions.forEachIndexed { index, (label, icon, run) ->
                    DropdownMenuItem(
                        onClick = {
                            menu = false
                            run()
                        },
                        text = { Text(stringResource(label)) },
                        leadingIcon = { Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(MenuDefaults.LeadingIconSize)) },
                        shape = MenuDefaults.itemShape(index, actions.size).shape,
                    )
                }
            }
        }
    }
}

/**
 * Rating a library: recommend it or not (a connected button group, nothing chosen at first), a few words if the user
 * wants (a counter, the limits the server gave), and whether it is posted anonymously (what that means said under the
 * switch). Only its buttons close it once something is typed. [draft]: what was typed before and couldn't be sent (whether
 * it recommends the library, its words, anonymous), in place of the review there is ([initial]).
 */
@Composable
private fun ReviewDialog(
    name: String, initial: Community.Review?, draft: Triple<Boolean, String, Boolean>?, maxLength: Int, maxLines: Int,
    onDismiss: () -> Unit, onPost: (up: Boolean, text: String, anonymous: Boolean) -> Unit,
) {
    var up by rememberSaveable { mutableStateOf(draft?.first ?: initial?.up) }
    var anonymous by rememberSaveable { mutableStateOf(draft?.third ?: (initial?.anonymous == true)) }
    val field = rememberTextFieldState()
    var filled by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (!filled) field.setTextAndPlaceCursorAtEnd(draft?.second ?: initial?.text.orEmpty())
        filled = true
    }
    val raw = field.text.toString()
    val text = Safe.text(raw, maxLength, multiline = true).trim()
    val tooLong = raw.length > maxLength
    val tooManyLines = text.lines().size > maxLines
    val typed = raw.isNotBlank() && raw != initial?.text
    AlertDialog(
        onDismissRequest = { if (!typed) onDismiss() },
        properties = androidx.compose.ui.window.DialogProperties(dismissOnClickOutside = !typed, dismissOnBackPress = !typed),
        title = { Text(stringResource(R.string.review_compose_title, name)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Spacing.Space200)) {
                val title = stringResource(R.string.review_choice)
                ChoiceGroup(title, listOf<Pair<Boolean?, String>>(true to stringResource(R.string.review_up), false to stringResource(R.string.review_down)), up) { up = it }
                OutlinedTextField(
                    state = field,
                    label = { Text(stringResource(R.string.review_text_label)) },
                    isError = tooLong || tooManyLines,
                    supportingText = {
                        Text(when {
                            tooManyLines -> stringResource(R.string.review_too_many_lines, maxLines)
                            else -> stringResource(R.string.review_counter, raw.length, maxLength)
                        })
                    },
                    lineLimits = TextFieldLineLimits.MultiLine(minHeightInLines = 3, maxHeightInLines = 6),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    Modifier.fillMaxWidth().heightIn(min = Spacing.Space700)
                        .toggleable(value = anonymous, role = Role.Switch, onValueChange = { anonymous = it }),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Spacing.Space150),
                ) {
                    Text(stringResource(R.string.review_anonymous_switch), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                    Switch(checked = anonymous, onCheckedChange = null)
                }
            }
        },
        confirmButton = {
            val choice = up
            TextButton(shapes = ButtonDefaults.shapes(), enabled = choice != null && !tooLong && !tooManyLines,
                onClick = { if (choice != null) onPost(choice, text, anonymous) }) { Text(stringResource(R.string.review_post)) }
        },
        dismissButton = { TextButton(shapes = ButtonDefaults.shapes(), onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) } },
    )
}

/** The check of an answer or review typed in a [TextInputDialog]: cleaned, within the limits, or null. */
internal fun replyText(raw: String, maxLength: Int, maxLines: Int): String? =
    Safe.text(raw, maxLength, multiline = true).trim().takeIf { it.isNotEmpty() && raw.length <= maxLength && it.lines().size <= maxLines }

/**
 * What the review pages share: answering, reporting, the dialogs for them, and the messages. [reload] reads the page
 * again after a change.
 */
private class ReviewActions(
    val ctx: Context, val res: android.content.res.Resources, val source: String, val snackbar: SnackbarHostState,
    val scope: kotlinx.coroutines.CoroutineScope, val reload: () -> Unit,
) {
    var dialog by mutableStateOf<String?>(null)
    var target by mutableStateOf<Community.Review?>(null)

    /** Answers that couldn't be sent, by review, and the last report that couldn't (its reason and details): not lost. */
    private val answers = HashMap<String, String>()
    private var report: Pair<String, String>? = null

    fun message(text: String) = scope.launch {
        snackbar.currentSnackbarData?.dismiss()
        snackbar.showSnackbar(text, withDismissAction = true, duration = SnackbarDuration.Long)
    }

    /** After [e] the page may show what isn't so any more: read again. */
    fun reloadAfter(e: Throwable) {
        if (e is Community.ApiException && e.code in setOf("not_found", "taken_down", "signed_out")) reload()
    }

    fun failed(e: Throwable) {
        reloadAfter(e)
        message(communityError(res, e))
    }

    /** The menu of review [r] for the user: answer it (its library's author), report it or its answer (others). */
    fun actions(r: Community.Review, signedIn: Boolean, author: Boolean): List<Triple<Int, Int, () -> Unit>> = buildList {
        if (r.canReply) {
            if (r.reply == null) add(Triple(R.string.review_reply, R.drawable.ic_rate_review) { open("reply", r) })
            else if (!r.reply.removed) {
                add(Triple(R.string.review_reply_edit, R.drawable.ic_edit) { open("reply", r) })
                add(Triple(R.string.review_reply_delete, R.drawable.ic_delete) { deleteReply(r) })
            }
        }
        if (signedIn && !r.mine) add(Triple(R.string.review_report, R.drawable.ic_error) { open("report", r) })
        if (signedIn && !author && r.reply != null && !r.reply.hidden && !r.reply.removed) {
            add(Triple(R.string.review_report_reply, R.drawable.ic_error) { open("report_reply", r) })
        }
    }

    fun open(what: String, r: Community.Review) {
        report = null
        target = r
        dialog = what
    }

    fun deleteReply(r: Community.Review) {
        val before = r.reply ?: return
        scope.launch {
            withContext(Dispatchers.IO) { runCatching { Community.deleteReply(ctx, source, r.id) } }.onSuccess {
                reload()
                snackbar.currentSnackbarData?.dismiss()
                val answer = snackbar.showSnackbar(res.getString(R.string.review_reply_deleted), actionLabel = res.getString(R.string.undo),
                    duration = SnackbarDuration.Long)
                if (answer == SnackbarResult.ActionPerformed) {
                    withContext(Dispatchers.IO) { runCatching { Community.reply(ctx, source, r.id, before.text) } }.onFailure(::failed)
                    reload()
                }
            }.onFailure(::failed)
        }
    }

    @Composable
    fun Dialogs(maxLength: Int, maxLines: Int) {
        val r = target ?: return
        when (dialog) {
            "reply" -> TextInputDialog(
                title = stringResource(R.string.review_reply_title, r.who ?: stringResource(R.string.review_anonymous)),
                initial = answers[r.id] ?: r.reply?.text.orEmpty(),
                confirm = stringResource(R.string.review_reply_send),
                invalid = stringResource(R.string.review_too_long, maxLength, maxLines),
                multiline = true,
                sticky = true,
                check = { replyText(it, maxLength, maxLines) },
                onDismiss = {
                    dialog = null
                    answers.remove(r.id)
                },
                onConfirm = { text ->
                    dialog = null
                    scope.launch {
                        withContext(Dispatchers.IO) { runCatching { Community.reply(ctx, source, r.id, text) } }
                            .onSuccess {
                                answers.remove(r.id)
                                reload()
                            }.onFailure {
                                answers[r.id] = text
                                failed(it)
                                if (mayStillWork(it) && dialog == null) open("reply", r)
                            }
                    }
                },
            )
            "report", "report_reply" -> {
                val reply = dialog == "report_reply"
                ReportDialog(
                    title = stringResource(if (reply) R.string.review_report_reply_title else R.string.review_report_title),
                    reasons = REVIEW_REASONS,
                    draft = report,
                    onDismiss = { dialog = null },
                    onReport = { reason, note ->
                        val what = dialog ?: return@ReportDialog
                        dialog = null
                        scope.launch {
                            withContext(Dispatchers.IO) { runCatching { Community.reportReview(ctx, source, r.id, reason, note, reply) } }
                                .onSuccess { message(res.getString(R.string.community_reported)) }.onFailure {
                                    failed(it)
                                    if (mayStillWork(it) && dialog == null) {
                                        open(what, r)
                                        report = reason to note
                                    }
                                }
                        }
                    },
                )
            }
        }
    }
}

/**
 * Library [id]'s page at [sourceArg]; without one (a library installed here from a community), at the source whose
 * catalog lists it (read off the main thread first).
 */
@Composable
internal fun CommunityLibraryScreen(nav: Nav, sourceArg: String?, id: String, name: String?, composeFirst: Boolean) {
    val ctx = LocalContext.current
    if (!Community.isId(id)) {
        LaunchedEffect(Unit) { nav.back?.invoke() }
        return
    }
    // (Null while looked for; "" when there is none.)
    val source by androidx.compose.runtime.produceState(sourceArg, sourceArg) {
        if (sourceArg == null) value = withContext(Dispatchers.IO) { runCatching { Community.sourceOf(ctx, id) }.getOrNull() }.orEmpty()
    }
    when (val s = source) {
        null -> Page(title = name ?: stringResource(R.string.review_page), onBack = nav.back) {
            item(contentType = "loading") {
                Box(Modifier.fillMaxWidth().padding(top = Spacing.Space700), contentAlignment = Alignment.Center) { LoadingIndicator() }
            }
        }
        "" -> LaunchedEffect(Unit) { nav.back?.invoke() }
        else -> LibraryReviews(nav, s, id, name, composeFirst)
    }
}

@Composable
private fun LibraryReviews(nav: Nav, source: String, id: String, name: String?, composeFirst: Boolean) {
    val ctx = LocalContext.current
    val res = LocalResources.current
    val locale = LocalConfiguration.current.locales[0]
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val resumed = LocalResumeCount.current
    var reload by remember { mutableIntStateOf(0) }
    val actions = remember { ReviewActions(ctx, res, source, snackbar, scope) { reload++ } }
    val login = remember(resumed, reload) { Community.login(ctx, source) }
    // Null: every review; true / false: those recommending it, or not.
    var filter by rememberSaveable { mutableStateOf<Boolean?>(null) }
    var entry by remember { mutableStateOf<Community.Entry?>(null) }
    var page by remember { mutableStateOf<Community.Reviews?>(null) }
    var items by remember { mutableStateOf(emptyList<Community.Review>()) }
    // The filter [items] were read with.
    var shownFilter by remember { mutableStateOf(filter) }
    var failedLoad by remember { mutableStateOf<Throwable?>(null) }
    var more by remember { mutableStateOf(false) }
    LaunchedEffect(reload, filter, resumed, login) {
        failedLoad = null
        withContext(Dispatchers.IO) { runCatching { Community.library(ctx, source, id) } }.onSuccess { entry = it }
        withContext(Dispatchers.IO) { runCatching { Community.reviews(ctx, source, id, 0, filter) } }
            .onSuccess {
                page = it
                items = it.items
                shownFilter = filter
            }
            .onFailure {
                if (page == null) failedLoad = it
                // (The list is still the earlier filter's: so is the chip.)
                else if (filter != shownFilter) {
                    filter = shownFilter
                    actions.failed(it)
                }
            }
    }
    fun loadMore() {
        if (more) return
        more = true
        val before = items
        scope.launch {
            withContext(Dispatchers.IO) { runCatching { Community.reviews(ctx, source, id, before.size, shownFilter) } }
                // (Read anew meanwhile, with another filter perhaps: these don't follow what is shown now.)
                .onSuccess { p -> if (items === before) items = (before + p.items).distinctBy { it.id } }.onFailure(actions::failed)
            more = false
        }
    }
    // Getting it, or a version newer than the copies of it here (installed from this catalog, or uploaded from here).
    val held = heldKey("community_library:$source$id")
    HeldMessages(held, snackbar)
    val download = rememberLibraryDownload(held, actions::reloadAfter)
    val local = remember(Store.tick.intValue, resumed, reload) {
        Store.config.libraries.filter { it.community == id && Community.cameFrom(ctx, it) == source || Community.uploaded(ctx, it.id, source) == id }.map { it.version }
    }
    val get = entry?.let { getLabel(it, local, mine = login != null && it.owner.equals(login, ignoreCase = true)) }?.takeIf { download.running == null }
    // Installed here (from this catalog): the server may not know yet that the user has it (installed before it kept that).
    val installed = remember(Store.tick.intValue) { Store.config.libraries.any { it.community == id && Community.cameFrom(ctx, it) == source } }
    var composing by rememberSaveable { mutableStateOf(false) }
    var draft by rememberSaveable { mutableStateOf<Triple<Boolean, String, Boolean>?>(null) }
    // Telling the server that the user has the library (it is downloaded again for that).
    var registering by remember { mutableStateOf(false) }
    var composeAsked by rememberSaveable { mutableStateOf(composeFirst) }
    val title = entry?.title(locale) ?: name ?: stringResource(R.string.review_page)

    /** Opens the rating dialog; first tells the server the user has the library, when it doesn't know. */
    fun compose() {
        val p = page ?: return
        if (p.canReview || p.mine != null) {
            composing = true
            return
        }
        if (p.why != "not_downloaded" || !installed || registering) return
        registering = true
        scope.launch {
            // (The library itself first, when it couldn't be read before.)
            withContext(Dispatchers.IO) { runCatching { Community.register(ctx, source, entry ?: Community.library(ctx, source, id)) } }
                .onSuccess {
                    reload++
                    composing = true
                }.onFailure(actions::failed)
            registering = false
        }
    }
    LaunchedEffect(page) {
        if (composeAsked && page != null) {
            composeAsked = false
            compose()
        }
    }

    fun post(up: Boolean, text: String, anonymous: Boolean) {
        composing = false
        scope.launch {
            withContext(Dispatchers.IO) { runCatching { Community.writeReview(ctx, source, id, up, text, anonymous) } }
                .onSuccess {
                    draft = null
                    RatingPrompt.done(ctx, id)
                    reload++
                    actions.message(res.getString(R.string.review_posted))
                }.onFailure {
                    // (Not sent, and it may still be: back to what was typed.)
                    draft = Triple(up, text, anonymous)
                    actions.failed(it)
                    if (mayStillWork(it)) composing = true
                }
        }
    }

    fun deleteMine(r: Community.Review) {
        scope.launch {
            withContext(Dispatchers.IO) { runCatching { Community.deleteReview(ctx, source, id) } }.onSuccess {
                reload++
                snackbar.currentSnackbarData?.dismiss()
                val answer = snackbar.showSnackbar(res.getString(R.string.review_deleted), actionLabel = res.getString(R.string.undo),
                    duration = SnackbarDuration.Long)
                if (answer == SnackbarResult.ActionPerformed) {
                    withContext(Dispatchers.IO) { runCatching { Community.writeReview(ctx, source, id, r.up, r.text, r.anonymous) } }.onFailure(actions::failed)
                    reload++
                }
            }.onFailure(actions::failed)
        }
    }

    val yoursHeader = stringResource(R.string.review_yours)
    Page(
        title = title, onBack = nav.back, snackbar = snackbar, fabSpace = true,
        fab = {
            if (get != null) {
                val label = stringResource(get)
                SmallExtendedFloatingActionButton(
                    text = { Text(label) },
                    icon = { Icon(painterResource(R.drawable.ic_download), contentDescription = label) },
                    onClick = { download.start(source, id, entry) },
                )
            }
        },
    ) {
        val p = page
        val e = entry
        // How far its download is, in place of the button.
        if (download.running == id) group(null, 1, id = "download") { _, shapes ->
            val label = stringResource(R.string.downloading)
            SegmentedListItem(
                verticalAlignment = listItemAlignment(),
                shapes = shapes,
                colors = segmentedColors(),
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                leadingContent = { ListIcon(R.drawable.ic_download) },
                supportingContent = { FractionProgress(download.fraction, label) },
            ) { Text(label) }
        }
        if (p == null) {
            item(contentType = "loading") {
                val why = failedLoad
                if (why != null) EmptyState(communityError(res, why), R.drawable.ic_error, error = true) {
                    androidx.compose.material3.FilledTonalButton(shapes = ButtonDefaults.shapes(), onClick = { reload++ }) { Text(stringResource(R.string.retry)) }
                } else {
                    val loading = stringResource(R.string.loading)
                    Box(Modifier.fillMaxWidth().padding(top = Spacing.Space700), contentAlignment = Alignment.Center) {
                        LoadingIndicator(Modifier.semantics { contentDescription = loading })
                    }
                }
            }
            return@Page
        }
        // Its ratings in a few words (with enough of them), then its figures: likes, downloads, and how many recommend it
        // or not.
        item(contentType = "figures", key = "figures") {
            Column(Modifier.fillMaxWidth().padding(horizontal = Spacing.Space200, vertical = Spacing.Space100),
                verticalArrangement = Arrangement.spacedBy(Spacing.Space150)) {
                RatingLabel(p.up, p.down)
                Figures(listOfNotNull(
                    e?.let { it.likes.toLong() to R.string.stat_likes },
                    e?.let { it.downloads to R.string.stat_downloads },
                    p.up.toLong() to R.string.review_figure_up,
                    p.down.toLong() to R.string.review_figure_down,
                ), Modifier.fillMaxWidth())
            }
        }
        val owner = e?.owner
        if (owner != null) group(null, 1, id = "author") { _, shapes ->
            NavItem(R.drawable.ic_account_circle, stringResource(R.string.community_author_page), e.who, shapes) { CommunityFeature.author(ctx, owner) }
        }
        // Wishing for an app's icon in it and telling its author of a problem, or, one's own, what it received of both.
        val words = buildList {
            if (e != null && (e.wishes == true || p.author && e.wishes != null)) add("wishes")
            if (e != null && (e.feedback == true || p.author && e.feedback != null)) add("feedback")
        }
        group(null, words.size, key = { words[it] }, id = "wishes") { i, shapes ->
            when (words[i]) {
                "wishes" -> if (p.author) NavItem(R.drawable.ic_wand_stars, stringResource(R.string.wishes), null, shapes) { WishPoolActivity.open(ctx, id) }
                    else NavItem(R.drawable.ic_wand_stars, stringResource(R.string.wish_make), null, shapes) { WishActivity.open(ctx, source, id) }
                else -> if (p.author) NavItem(R.drawable.ic_feedback, stringResource(R.string.feedback), null, shapes) { FeedbackInboxActivity.open(ctx, id) }
                    else NavItem(R.drawable.ic_feedback, stringResource(R.string.feedback_write), null, shapes) { FeedbackWriteActivity.open(ctx, source, id) }
            }
        }
        // The user's own review, or how to write one.
        val mine = p.mine
        val ownRows = when {
            mine != null -> 1
            p.canReview -> 1
            p.why == "signed_out" -> 1
            p.why == "not_downloaded" -> 1
            else -> 0
        }
        group(yoursHeader, ownRows, id = "mine") { _, shapes ->
            when {
                mine != null -> ReviewItem(mine, source, shapes, actions = buildList {
                    if (!mine.removed) add(Triple(R.string.edit, R.drawable.ic_edit) { composing = true })
                    add(Triple(R.string.delete, R.drawable.ic_delete) { deleteMine(mine) })
                })
                p.canReview || (p.why == "not_downloaded" && installed) -> SegmentedListItem(
                    verticalAlignment = listItemAlignment(),
                    onClick = { compose() },
                    enabled = !registering,
                    shapes = shapes,
                    colors = segmentedColors(),
                    leadingContent = { ListIcon(R.drawable.ic_rate_review) },
                    trailingContent = { if (registering) LoadingIndicator(Modifier.size(Spacing.Space300)) },
                ) { Text(stringResource(R.string.review_write)) }
                p.why == "signed_out" -> NavItem(R.drawable.ic_account_circle, stringResource(R.string.review_sign_in), null, shapes) { CommunityFeature.signIn(ctx) }
                else -> NavItem(R.drawable.ic_rate_review, stringResource(R.string.review_write), stringResource(R.string.err_not_downloaded), shapes,
                    enabled = false) {}
            }
        }
        // The reviews with words: all, or those recommending it, or not.
        item(contentType = "header", key = "reviews_header") { GroupHeader(stringResource(R.string.review_list)) }
        if (p.withWords > 0) item(contentType = "chips", key = "filters") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.Space100)) {
                listOf(null to R.string.review_filter_all, true to R.string.review_filter_up, false to R.string.review_filter_down).forEach { (key, label) ->
                    FilterChip(shapes = FilterChipDefaults.shapes(), selected = filter == key, onClick = { filter = key },
                        label = { ChipLabel(stringResource(label)) }, leadingIcon = filterCheck(filter == key))
                }
            }
        }
        val shown = items.filter { !it.mine }
        if (shown.isEmpty()) {
            item(contentType = "empty", key = "none") {
                Text(stringResource(when (filter) {
                    true -> R.string.review_none_up
                    false -> R.string.review_none_down
                    null -> R.string.review_none
                }), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = Spacing.Space200, vertical = Spacing.Space200))
            }
        } else group(null, shown.size, key = { shown[it].id }, id = "reviews") { i, shapes ->
            val r = shown[i]
            ReviewItem(r, source, shapes, actions = actions.actions(r, login != null, p.author))
        }
        if (items.size < p.total) item(contentType = "more", key = "more") {
            Box(Modifier.fillMaxWidth().padding(top = Spacing.Space200), contentAlignment = Alignment.Center) {
                if (more) LoadingIndicator() else TextButton(shapes = ButtonDefaults.shapes(), onClick = ::loadMore) { Text(stringResource(R.string.review_more)) }
            }
        }
    }

    val p = page
    if (composing && p != null) ReviewDialog(title, p.mine, draft, p.maxLength, p.maxLines, onDismiss = {
        composing = false
        draft = null
    }, onPost = ::post)
    actions.Dialogs(p?.maxLength ?: Community.REVIEW_MAX, p?.maxLines ?: Community.REVIEW_LINES)
}

@Composable
internal fun ReviewListScreen(nav: Nav, received: Boolean) {
    val ctx = LocalContext.current
    val res = LocalResources.current
    val source = remember { Community.current(ctx) }
    val signedIn = remember(source) { source != null && Community.login(ctx, source) != null }
    if (source == null || !signedIn) {
        LaunchedEffect(Unit) { nav.back?.invoke() }
        return
    }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var reload by remember { mutableIntStateOf(0) }
    val actions = remember { ReviewActions(ctx, res, source, snackbar, scope) { reload++ } }
    var items by remember { mutableStateOf<List<Community.Review>?>(null) }
    var total by remember { mutableIntStateOf(0) }
    var failedLoad by remember { mutableStateOf<Throwable?>(null) }
    var more by remember { mutableStateOf(false) }
    LaunchedEffect(reload) {
        failedLoad = null
        withContext(Dispatchers.IO) {
            runCatching {
                if (received) Community.receivedReviews(ctx, source).let { it.items to it.total }
                else Community.writtenReviews(ctx, source).let { it to it.size }
            }
        }.onSuccess { (list, n) ->
            items = list
            total = n
            // Read: none of them is new any more (marked so on this page until it is read again).
            withContext(Dispatchers.IO) { bestEffort { if (received) Community.reviewsSeen(ctx, source) else Community.repliesSeen(ctx, source) } }
        }.onFailure { if (items == null) failedLoad = it else actions.failed(it) }
    }
    fun loadMore() {
        val list = items ?: return
        if (more || !received) return
        more = true
        scope.launch {
            withContext(Dispatchers.IO) { runCatching { Community.receivedReviews(ctx, source, list.size) } }
                .onSuccess { r -> items = (list + r.items).distinctBy { it.id } }.onFailure(actions::failed)
            more = false
        }
    }
    Page(title = stringResource(if (received) R.string.me_reviews_received else R.string.me_reviews_written), onBack = nav.back, snackbar = snackbar) {
        val list = items
        when {
            list == null -> item(contentType = "loading") {
                val why = failedLoad
                if (why != null) EmptyState(communityError(res, why), R.drawable.ic_error, error = true) {
                    androidx.compose.material3.FilledTonalButton(shapes = ButtonDefaults.shapes(), onClick = { reload++ }) { Text(stringResource(R.string.retry)) }
                } else {
                    val loading = stringResource(R.string.loading)
                    Box(Modifier.fillMaxWidth().padding(top = Spacing.Space700), contentAlignment = Alignment.Center) {
                        LoadingIndicator(Modifier.semantics { contentDescription = loading })
                    }
                }
            }
            list.isEmpty() -> item(contentType = "empty") {
                EmptyState(stringResource(if (received) R.string.review_none else R.string.review_none_written), R.drawable.ic_reviews)
            }
            else -> {
                group(null, list.size, key = { list[it].id }, id = "reviews") { i, shapes ->
                    val r = list[i]
                    ReviewItem(r, source, shapes, library = r.libraryName ?: stringResource(R.string.review_page),
                        actions = if (received) actions.actions(r, signedIn = true, author = true) else emptyList(),
                        onClick = { CommunityLibraryActivity.open(ctx, r.library, source, r.libraryName) })
                }
                if (received && list.size < total) item(contentType = "more", key = "more") {
                    Box(Modifier.fillMaxWidth().padding(top = Spacing.Space200), contentAlignment = Alignment.Center) {
                        if (more) LoadingIndicator() else TextButton(shapes = ButtonDefaults.shapes(), onClick = ::loadMore) { Text(stringResource(R.string.review_more)) }
                    }
                }
            }
        }
    }
    actions.Dialogs(Community.REVIEW_MAX, Community.REVIEW_LINES)
}

/**
 * How a catalog ranks by rating: the lower bound of the Wilson score interval (95 %) of the share recommending it, so
 * that a library two people recommend doesn't rank above one a hundred recommend and two don't.
 */
fun ratingScore(up: Int, down: Int): Double {
    val n = (up + down).toDouble()
    if (n <= 0) return 0.0
    val z = 1.96
    val p = up / n
    return (p + z * z / (2 * n) - z * kotlin.math.sqrt((p * (1 - p) + z * z / (4 * n)) / n)) / (1 + z * z / n)
}

/**
 * A library's ratings as a label in Steam's words ([RatingLevel], as the community's web pages say them), on a tonal
 * container like the other states under a library ([StatusLabel]): the recommending levels on primary container, the
 * not recommending ones on error container, mixed on tertiary container (m3's accent for what should stand apart from
 * primary), so the three read apart at a glance as Steam's three colours do. Nothing with too few ratings.
 */
@Composable
fun RatingLabel(up: Int, down: Int) {
    val level = RatingLevel.of(up, down) ?: return
    val c = MaterialTheme.colorScheme
    when {
        level.positive -> StatusLabel(ratingLevelText(level), c.primaryContainer, c.onPrimaryContainer)
        level.negative -> StatusLabel(ratingLevelText(level), c.errorContainer, c.onErrorContainer)
        else -> StatusLabel(ratingLevelText(level), c.tertiaryContainer, c.onTertiaryContainer)
    }
}

/** [level]'s words. */
@Composable
private fun ratingLevelText(level: RatingLevel): String =
    stringResource(when (level) {
        RatingLevel.OVERWHELMINGLY_POSITIVE -> R.string.rating_level_overwhelmingly_positive
        RatingLevel.VERY_POSITIVE -> R.string.rating_level_very_positive
        RatingLevel.POSITIVE -> R.string.rating_level_positive
        RatingLevel.MOSTLY_POSITIVE -> R.string.rating_level_mostly_positive
        RatingLevel.MIXED -> R.string.rating_level_mixed
        RatingLevel.MOSTLY_NEGATIVE -> R.string.rating_level_mostly_negative
        RatingLevel.NEGATIVE -> R.string.rating_level_negative
        RatingLevel.VERY_NEGATIVE -> R.string.rating_level_very_negative
        RatingLevel.OVERWHELMINGLY_NEGATIVE -> R.string.rating_level_overwhelmingly_negative
    })

/** The line for a library's ratings in a list: the share recommending it, of how many; or that there are none yet. */
@Composable
fun ratingLine(up: Int, down: Int): String {
    val n = up + down
    return if (n == 0) stringResource(R.string.community_no_ratings)
    else pluralStringResource(R.plurals.community_rating, n, (up * 100 + n / 2) / n, n)
}

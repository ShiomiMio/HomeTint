// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package moe.shiomi.hometint.app.ui

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.ListItemShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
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
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import java.text.DateFormat
import java.util.Date
import java.util.TimeZone
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.shiomi.hometint.R
import moe.shiomi.hometint.app.CommunityFeature
import moe.shiomi.hometint.app.data.AppEntry
import moe.shiomi.hometint.app.data.Community
import moe.shiomi.hometint.app.data.Feedbacks
import moe.shiomi.hometint.app.data.UiTasks
import moe.shiomi.hometint.format.Safe
import moe.shiomi.hometint.format.bestEffort

/** Feedback on community libraries: the user's own with what became of it, and what their libraries received. */
class FeedbackActivity : ComposeActivity() {
    @Composable
    override fun Content() = CommunityFeature.Page(this) { FeedbackScreen(ActivityNav(this)) }

    companion object {
        fun intent(ctx: Context) = Intent(ctx, FeedbackActivity::class.java)

        fun open(ctx: Context) = ctx.startActivity(intent(ctx))
    }
}

/** Telling a library's author of a problem: with its icon for an app, or with the library. */
class FeedbackWriteActivity : ComposeActivity() {
    @Composable
    override fun Content() = CommunityFeature.Page(this) {
        FeedbackWriteScreen(ActivityNav(this), intent.getStringExtra(EXTRA_SOURCE).orEmpty(), intent.getStringExtra(EXTRA_LIBRARY).orEmpty())
    }

    companion object {
        private const val EXTRA_SOURCE = "source"
        private const val EXTRA_LIBRARY = "library"

        fun open(ctx: Context, source: String, library: String) =
            ctx.startActivity(Intent(ctx, FeedbackWriteActivity::class.java).putExtra(EXTRA_SOURCE, source).putExtra(EXTRA_LIBRARY, library))
    }
}

/** The feedback one of the user's libraries received, and answering it. */
class FeedbackInboxActivity : ComposeActivity() {
    @Composable
    override fun Content() = CommunityFeature.Page(this) { FeedbackInboxScreen(ActivityNav(this), intent.getStringExtra(EXTRA_LIBRARY).orEmpty()) }

    companion object {
        private const val EXTRA_LIBRARY = "library"

        fun open(ctx: Context, library: String) = ctx.startActivity(Intent(ctx, FeedbackInboxActivity::class.java).putExtra(EXTRA_LIBRARY, library))
    }
}

/** The page that says feedback was sent (from the page over it). */
private const val PAGE = "feedback"

private fun Feedbacks.Status.label() = when (this) {
    Feedbacks.Status.OPEN -> R.string.feedback_open
    Feedbacks.Status.FIXED -> R.string.feedback_fixed
    Feedbacks.Status.DECLINED -> R.string.feedback_declined
    Feedbacks.Status.REMOVED -> R.string.wish_removed
}

@Composable
private fun FeedbackStatus(status: Feedbacks.Status) {
    val c = MaterialTheme.colorScheme
    val (container, content) = when (status) {
        Feedbacks.Status.FIXED -> c.primaryContainer to c.onPrimaryContainer
        Feedbacks.Status.OPEN -> c.tertiaryContainer to c.onTertiaryContainer
        else -> c.surfaceContainerHighest to c.onSurfaceVariant
    }
    StatusLabel(stringResource(status.label()), container, content)
}

/** What is new in feedback, for the row that leads there; null when nothing is. */
@Composable
internal fun feedbackNews(news: Feedbacks.News?): String? = if (news == null) null else lines(
    news.fixed.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.feedback_were_fixed, it, it) },
    news.new.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.feedback_new, it, it) },
).ifEmpty { null }

/** The picture of the app a feedback is about; the library's own sign when it is about none. */
@Composable
private fun FeedbackIcon(app: Feedbacks.App?, here: AppEntry?, source: String, icon: moe.shiomi.hometint.app.data.Wishes.Icon? = null) {
    if (app != null) WishIcon(app.name, here, source, icon)
    else Box(Modifier.size(Spacing.Space700), contentAlignment = Alignment.Center) { ListIcon(R.drawable.ic_collections) }
}

// ---- the user's own, and their libraries' ----------------------------------------------------------------------------

@Composable
internal fun FeedbackScreen(nav: Nav) {
    val ctx = LocalContext.current
    val res = LocalResources.current
    val locale = LocalConfiguration.current.locales[0]
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val held = heldKey(PAGE)
    HeldMessages(held, snackbar)
    val resumed = LocalResumeCount.current
    var reload by remember { mutableIntStateOf(0) }
    val source = remember { Community.current(ctx) }
    if (source == null) {
        LaunchedEffect(Unit) { nav.back?.invoke() }
        return
    }
    val login = remember(resumed, reload) { Community.login(ctx, source) }
    var mine by remember(login) { mutableStateOf<List<Feedbacks.Mine>?>(null) }
    var inboxes by remember(login) { mutableStateOf(emptyList<Feedbacks.Inbox>()) }
    var failedLoad by remember(login) { mutableStateOf<Throwable?>(null) }
    LaunchedEffect(reload, resumed, login) {
        if (login == null) return@LaunchedEffect
        failedLoad = null
        withContext(Dispatchers.IO) { runCatching { Feedbacks.mine(ctx, source) to Feedbacks.inboxes(ctx, source) } }.onSuccess { (m, i) ->
            mine = m
            inboxes = i
            // (Shown now: what was fixed is told once.)
            if (m.any { it.new }) withContext(Dispatchers.IO) { bestEffort { Feedbacks.seen(ctx, source, received = false) } }
        }.onFailure { if (signedOut(it)) reload++ else if (mine == null) failedLoad = it }
    }
    fun failed(e: Throwable) {
        if (signedOut(e)) reload++
        UiTasks.say(held, UiTasks.Message({ communityError(it, e) }, dismissible = true))
    }
    fun withdraw(f: Feedbacks.Mine) {
        scope.launch {
            withContext(Dispatchers.IO) { runCatching { Feedbacks.withdraw(ctx, source, f.id) } }.onSuccess {
                mine = mine?.filter { it.id != f.id }
                snackbar.currentSnackbarData?.dismiss()
                val r = snackbar.showSnackbar(res.getString(R.string.feedback_withdrawn), actionLabel = res.getString(R.string.undo), duration = SnackbarDuration.Long)
                if (r == SnackbarResult.ActionPerformed) {
                    withContext(Dispatchers.IO) { runCatching { Feedbacks.restore(ctx, source, f.id) } }.onFailure(::failed)
                    reload++
                }
            }.onFailure(::failed)
        }
    }
    val apps = rememberApps()
    val byPackage = remember(apps) { apps.distinctBy { it.pkg }.associateBy { it.pkg } }
    val receivedHeader = stringResource(R.string.feedback_received)
    val mineHeader = stringResource(R.string.feedback_mine)

    @Composable
    fun Item(f: Feedbacks.Mine, shapes: ListItemShapes) = SegmentedListItem(
        verticalAlignment = listItemAlignment(),
        shapes = shapes,
        colors = segmentedColors(),
        leadingContent = { FeedbackIcon(f.app, byPackage[f.app?.pkg], source) },
        supportingContent = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.Space50)) {
                Text(lines(f.app?.name, f.libraryTitle(locale), f.version.takeIf { f.status == Feedbacks.Status.FIXED && it.isNotEmpty() }?.let { stringResource(R.string.version_value, it) },
                    DateFormat.getDateInstance(DateFormat.MEDIUM, locale).format(Date(f.at))))
                FeedbackStatus(f.status)
            }
        },
        trailingContent = {
            ActionsMenu(buildList {
                if (f.listed) add(Triple(R.string.library_view_community, R.drawable.ic_reviews) { CommunityLibraryActivity.open(ctx, f.library, source, f.libraryTitle(locale)) })
                add(if (f.status == Feedbacks.Status.OPEN) Triple(R.string.feedback_withdraw, R.drawable.ic_undo) { withdraw(f) }
                    else Triple(R.string.delete, R.drawable.ic_delete) { withdraw(f) })
            })
        },
    ) { Text(f.text) }

    Page(title = stringResource(R.string.feedback), onBack = nav.back, snackbar = snackbar) {
        val list = mine
        if (login == null) {
            group(null, 1, id = "sign_in") { _, shapes -> NavItem(R.drawable.ic_account_circle, stringResource(R.string.feedback_sign_in), null, shapes) { CommunityFeature.signIn(ctx) } }
            return@Page
        }
        if (list == null) {
            item(contentType = "loading") { PageState(failedLoad) { reload++ } }
            return@Page
        }
        group(receivedHeader, inboxes.size, key = { inboxes[it].library }, id = "inboxes") { i, shapes ->
            val b = inboxes[i]
            NavItem(R.drawable.ic_collections, b.title(locale), lines(
                pluralStringResource(R.plurals.feedback_count, b.open, b.open).takeIf { b.open > 0 },
                pluralStringResource(R.plurals.feedback_new, b.new, b.new).takeIf { b.new > 0 },
                stringResource(R.string.err_feedback_off).takeIf { !b.on },
            ), shapes) { FeedbackInboxActivity.open(ctx, b.library) }
        }
        if (list.isEmpty() && inboxes.isEmpty()) item(contentType = "empty", key = "none") { EmptyState(stringResource(R.string.feedback_none), R.drawable.ic_feedback) }
        else group(mineHeader, list.size, key = { list[it].id }, id = "mine") { i, shapes -> Item(list[i], shapes) }
    }
}

// ---- writing it ------------------------------------------------------------------------------------------------------

@Composable
internal fun FeedbackWriteScreen(nav: Nav, source: String, library: String) {
    val ctx = LocalContext.current
    val locale = LocalConfiguration.current.locales[0]
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current
    if (source.isEmpty() || !Community.isId(library)) {
        LaunchedEffect(Unit) { nav.back?.invoke() }
        return
    }
    val held = heldKey("feedback_write")
    val list = heldKey(PAGE)
    HeldMessages(held, snackbar)
    val resumed = LocalResumeCount.current
    var reload by remember { mutableIntStateOf(0) }
    val login = remember(resumed, reload) { Community.login(ctx, source) }
    var entry by remember { mutableStateOf<Community.Entry?>(null) }
    var failedLoad by remember { mutableStateOf<Throwable?>(null) }
    LaunchedEffect(reload) {
        failedLoad = null
        withContext(Dispatchers.IO) { runCatching { Community.library(ctx, source, library) } }.onSuccess { entry = it }.onFailure { if (entry == null) failedLoad = it }
    }
    val entries = rememberApps()
    // The app's name and package.
    var app by rememberSaveable { mutableStateOf<Pair<String, String>?>(null) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val cn = r.data?.getStringExtra(AppsActivity.EXTRA_COMPONENT)?.let(ComponentName::unflattenFromString) ?: return@rememberLauncherForActivityResult
        app = (entries.firstOrNull { it.component == cn }?.label ?: cn.packageName) to cn.packageName
    }
    val field = rememberTextFieldState()
    val raw = field.text.toString()
    val text = Safe.text(raw, Feedbacks.TEXT_MAX + 1, multiline = true).trim()
    val tooLong = text.length > Feedbacks.TEXT_MAX
    val ready = !tooLong && text.any { it.isLetterOrDigit() || it.isSurrogate() }
    var busy by remember { mutableStateOf(false) }
    // Sent as soon as the user is signed in.
    var pending by rememberSaveable { mutableStateOf(false) }

    fun failed(e: Throwable) {
        if (signedOut(e)) reload++
        UiTasks.say(held, UiTasks.Message({ communityError(it, e) }, dismissible = true))
    }
    val signIn = rememberSignIn(source, onError = {
        pending = false
        failed(it)
    }) { reload++ }

    fun send() {
        if (busy || !ready) return
        keyboard?.hide()
        if (login == null) {
            pending = true
            return signIn.start()
        }
        busy = true
        scope.launch {
            withContext(Dispatchers.IO) { runCatching { Feedbacks.write(ctx, source, library, text, app?.let { (name, pkg) -> Feedbacks.App(name, pkg) }) } }.onSuccess {
                // Among the user's feedback, where it is now.
                UiTasks.say(list, UiTasks.Message({ it.getString(R.string.feedback_sent) }, long = false))
                ctx.startActivity(FeedbackActivity.intent(ctx).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
                nav.back?.invoke()
            }.onFailure(::failed)
            busy = false
        }
    }
    LaunchedEffect(login, pending) {
        if (pending && login != null) {
            pending = false
            send()
        }
    }

    Page(title = stringResource(R.string.feedback_write), onBack = nav.back, snackbar = snackbar) {
        val e = entry
        if (e == null) {
            item(contentType = "loading") { PageState(failedLoad) { reload++ } }
            return@Page
        }
        if (e.feedback != true) {
            item(contentType = "empty") { EmptyState(stringResource(R.string.err_feedback_off), R.drawable.ic_feedback) }
            return@Page
        }
        group(null, 2, id = "about") { i, shapes ->
            if (i == 0) SegmentedListItem(verticalAlignment = listItemAlignment(), shapes = shapes, colors = segmentedColors(),
                leadingContent = { FeedbackIcon(null, null, source) }, supportingContent = { Text(lines(e.who)) }) { Text(e.title(locale)) }
            else {
                val a = app
                SegmentedListItem(
                    onClick = { pick.launch(Intent(ctx, AppsActivity::class.java).putExtra(AppsActivity.EXTRA_PICK, true).putExtra(AppsActivity.EXTRA_ANY, true)) },
                    onLongClick = null, verticalAlignment = listItemAlignment(), shapes = shapes, colors = segmentedColors(),
                    leadingContent = {
                        if (a == null) Box(Modifier.size(Spacing.Space700), contentAlignment = Alignment.Center) { ListIcon(R.drawable.ic_apps) }
                        else FeedbackIcon(Feedbacks.App(a.first, a.second), entries.firstOrNull { it.pkg == a.second }, source)
                    },
                    supportingContent = { Text(a?.first ?: stringResource(R.string.feedback_app_none)) },
                    trailingContent = if (a == null) null else ({ TooltipIconButton(R.drawable.ic_close, stringResource(R.string.feedback_app_clear)) { app = null } }),
                ) { Text(stringResource(R.string.feedback_app)) }
            }
        }
        item(contentType = "field", key = "field") {
            Column(Modifier.fillMaxWidth().padding(top = Spacing.Space200), verticalArrangement = Arrangement.spacedBy(Spacing.Space150)) {
                OutlinedTextField(
                    state = field,
                    label = { Text(stringResource(R.string.feedback_text)) },
                    isError = tooLong,
                    supportingText = { Text(stringResource(R.string.review_counter, text.length, Feedbacks.TEXT_MAX)) },
                    lineLimits = TextFieldLineLimits.MultiLine(minHeightInLines = 5, maxHeightInLines = 12),
                    modifier = Modifier.fillMaxWidth(),
                )
                Button(shapes = ButtonDefaults.shapes(), enabled = ready && !busy && !signIn.busy, onClick = ::send, modifier = Modifier.align(Alignment.End)) {
                    Text(stringResource(R.string.feedback_send))
                }
            }
        }
    }
}

// ---- what a library received -----------------------------------------------------------------------------------------

@Composable
internal fun FeedbackInboxScreen(nav: Nav, library: String) {
    val ctx = LocalContext.current
    val res = LocalResources.current
    val locale = LocalConfiguration.current.locales[0]
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val source = remember { Community.current(ctx) }
    val signedIn = remember(source) { source != null && Community.login(ctx, source) != null }
    if (source == null || !signedIn || !Community.isId(library)) {
        LaunchedEffect(Unit) { nav.back?.invoke() }
        return
    }
    val resumed = LocalResumeCount.current
    var reload by remember { mutableIntStateOf(0) }
    var inbox by remember { mutableStateOf<Feedbacks.Inbox?>(null) }
    var failedLoad by remember { mutableStateOf<Throwable?>(null) }
    LaunchedEffect(reload, resumed) {
        failedLoad = null
        withContext(Dispatchers.IO) { runCatching { Feedbacks.inbox(ctx, source, library) } }.onSuccess {
            inbox = it
            if (it.new > 0) withContext(Dispatchers.IO) { bestEffort { Feedbacks.seen(ctx, source, received = true) } }
        }.onFailure { if (signedOut(it)) nav.back?.invoke() else if (inbox == null) failedLoad = it }
    }
    var busy by remember { mutableStateOf(false) }
    var filter by rememberSaveable { mutableStateOf<Feedbacks.Status?>(null) }
    var reporting by rememberSaveable { mutableStateOf<String?>(null) }
    var draft by rememberSaveable { mutableStateOf<Pair<String, String>?>(null) }
    fun message(text: String) = scope.launch {
        snackbar.currentSnackbarData?.dismiss()
        snackbar.showSnackbar(text, withDismissAction = true, duration = SnackbarDuration.Long)
    }
    fun failed(e: Throwable) {
        message(communityError(res, e))
        reload++
    }
    fun answer(id: String, action: String) {
        if (busy) return
        busy = true
        scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { Feedbacks.answer(ctx, source, library, id, action) } }
            busy = false
            r.onSuccess {
                inbox = it
                snackbar.currentSnackbarData?.dismiss()
                val a = snackbar.showSnackbar(res.getString(if (action == "delete") R.string.feedback_deleted else R.string.feedback_updated),
                    actionLabel = res.getString(R.string.undo), duration = SnackbarDuration.Long)
                if (a == SnackbarResult.ActionPerformed) {
                    withContext(Dispatchers.IO) { runCatching { Feedbacks.answer(ctx, source, library, id, "undo") } }.onSuccess { b -> inbox = b }.onFailure(::failed)
                }
            }.onFailure(::failed)
        }
    }
    fun take(on: Boolean) {
        if (busy) return
        busy = true
        scope.launch {
            withContext(Dispatchers.IO) { runCatching { Feedbacks.take(ctx, source, library, on) } }.onSuccess { inbox = it }.onFailure(::failed)
            busy = false
        }
    }
    val entries = rememberApps()
    val byPackage = remember(entries) { entries.distinctBy { it.pkg }.associateBy { it.pkg } }
    val b = inbox
    val rows = b?.rows.orEmpty()
    val statuses = Feedbacks.Status.entries.filter { s -> rows.any { it.status == s } }
    val shownFilter = filter?.takeIf { it in statuses }
    val shown = rows.filter { shownFilter == null || it.status == shownFilter }
    // (Whole days, counted in UTC.)
    val days = remember(locale) { DateFormat.getDateInstance(DateFormat.MEDIUM, locale).apply { timeZone = TimeZone.getTimeZone("UTC") } }

    @Composable
    fun Item(r: Feedbacks.Row, shapes: ListItemShapes) = SegmentedListItem(
        verticalAlignment = listItemAlignment(),
        shapes = shapes,
        colors = segmentedColors(),
        leadingContent = { FeedbackIcon(r.app, byPackage[r.app?.pkg], source, r.icons.firstOrNull { !it.mono } ?: r.icons.firstOrNull()) },
        supportingContent = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.Space50)) {
                Text(lines(r.app?.name, r.app?.pkg?.takeIf { it != r.app.name }, r.about.takeIf { it.isNotEmpty() }?.let { stringResource(R.string.version_value, it) },
                    days.format(Date(r.day * 86_400_000))))
                FeedbackStatus(r.status)
            }
        },
        trailingContent = {
            ActionsMenu(buildList {
                if (r.status != Feedbacks.Status.FIXED) add(Triple(R.string.feedback_mark_fixed, R.drawable.ic_check_circle) { answer(r.id, "fix") })
                if (r.status != Feedbacks.Status.DECLINED) add(Triple(R.string.feedback_mark_declined, R.drawable.ic_block) { answer(r.id, "decline") })
                if (r.status != Feedbacks.Status.OPEN) add(Triple(R.string.feedback_reopen, R.drawable.ic_undo) { answer(r.id, "reopen") })
                add(Triple(R.string.delete, R.drawable.ic_delete) { answer(r.id, "delete") })
                add(Triple(R.string.community_report, R.drawable.ic_error) { reporting = r.id })
            })
        },
    ) { Text(r.text) }

    Page(title = b?.title(locale) ?: stringResource(R.string.feedback), onBack = nav.back, snackbar = snackbar) {
        if (b == null) {
            item(contentType = "loading") { PageState(failedLoad) { reload++ } }
            return@Page
        }
        group(null, 1, id = "take") { _, shapes -> SettingItem(R.drawable.ic_feedback, stringResource(R.string.feedback_take), null, b.on, shapes, enabled = !busy, onChange = ::take) }
        if (rows.isEmpty()) item(contentType = "empty", key = "none") { EmptyState(stringResource(R.string.feedback_none), R.drawable.ic_feedback) }
        if (statuses.size > 1) item(contentType = "chips", key = "filters") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.Space100), modifier = Modifier.padding(top = Spacing.Space200)) {
                (listOf<Feedbacks.Status?>(null) + statuses).forEach { s ->
                    FilterChip(shapes = FilterChipDefaults.shapes(), selected = shownFilter == s, onClick = { filter = s },
                        label = { ChipLabel(stringResource(s?.label() ?: R.string.filter_all)) }, leadingIcon = filterCheck(shownFilter == s))
                }
            }
        }
        group(null, shown.size, key = { shown[it].id }, id = "feedback") { i, shapes -> Item(shown[i], shapes) }
    }
    val row = reporting
    if (row != null) ReportDialog(title = stringResource(R.string.feedback_report), reasons = REVIEW_REASONS, draft = draft, onDismiss = {
        reporting = null
        draft = null
    }) { reason, note ->
        reporting = null
        scope.launch {
            withContext(Dispatchers.IO) { runCatching { Feedbacks.report(ctx, source, library, row, reason, note) } }.onSuccess {
                draft = null
                inbox = it
                message(res.getString(R.string.community_reported))
            }.onFailure {
                failed(it)
                // (Not sent, and it may still be: back to what was typed.)
                if (mayStillWork(it)) {
                    draft = reason to note
                    reporting = row
                }
            }
        }
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package moe.shiomi.hometint.app.ui

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.shiomi.hometint.R
import moe.shiomi.hometint.app.CommunityFeature
import moe.shiomi.hometint.app.data.Community

/** The signed-in user's own figures: the last week, the last month, in all, and for each of their libraries. */
class CreatorStatsActivity : ComposeActivity() {
    @Composable
    override fun Content() = CommunityFeature.Page(this) { CreatorStatsScreen(ActivityNav(this)) }

    companion object {
        fun open(ctx: Context) = ctx.startActivity(Intent(ctx, CreatorStatsActivity::class.java))
    }
}

/** This server's site owner and administrators; the owner asks people to be one, an administrator can give it up. */
class CommunityAdminsActivity : ComposeActivity() {
    @Composable
    override fun Content() = CommunityFeature.Page(this) { CommunityAdminsScreen(ActivityNav(this)) }

    companion object {
        fun open(ctx: Context) = ctx.startActivity(Intent(ctx, CommunityAdminsActivity::class.java))
    }
}

@Composable
private fun Loading(failed: Boolean, retry: () -> Unit) {
    if (failed) EmptyState(stringResource(R.string.community_unavailable), R.drawable.ic_error, error = true) {
        FilledTonalButton(shapes = ButtonDefaults.shapes(), onClick = retry) { Text(stringResource(R.string.retry)) }
    } else {
        val loading = stringResource(R.string.loading)
        Box(Modifier.fillMaxWidth().padding(top = Spacing.Space700), contentAlignment = Alignment.Center) {
            LoadingIndicator(Modifier.semantics { contentDescription = loading })
        }
    }
}

/** A list item holding figures under a title (a period, a library). */
// (labels is an optional slot above the figures, not the item's content; onClick stays last.)
@Suppress("ComposableLambdaParameterNaming", "ComposableLambdaParameterPosition")
@Composable
private fun FiguresItem(title: String, figures: List<Pair<Long, Int>>, shapes: androidx.compose.material3.ListItemShapes,
                        labels: (@Composable () -> Unit)? = null, onClick: (() -> Unit)? = null) {
    val supporting = @Composable {
        Column(verticalArrangement = Arrangement.spacedBy(Spacing.Space100)) {
            labels?.invoke()
            Figures(figures, Modifier.fillMaxWidth().padding(top = Spacing.Space50))
        }
    }
    if (onClick != null) SegmentedListItem(onClick = onClick, shapes = shapes, colors = segmentedColors(), supportingContent = supporting) { Text(title) }
    else SegmentedListItem(shapes = shapes, colors = segmentedColors(), supportingContent = supporting) { Text(title) }
}

@Composable
internal fun CreatorStatsScreen(nav: Nav) {
    val ctx = LocalContext.current
    val source = remember { Community.current(ctx) }
    val signedIn = remember(source) { source != null && Community.login(ctx, source) != null }
    if (source == null || !signedIn) {
        LaunchedEffect(Unit) { nav.back?.invoke() }
        return
    }
    var reload by remember { mutableIntStateOf(0) }
    var stats by remember { mutableStateOf<Community.Stats?>(null) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(reload) {
        failed = false
        withContext(Dispatchers.IO) { runCatching { Community.stats(ctx, source) } }
            .onSuccess { stats = it }.onFailure { failed = stats == null }
    }
    val librariesHeader = stringResource(R.string.stats_libraries)
    Page(title = stringResource(R.string.me_stats), onBack = nav.back) {
        val s = stats
        if (s == null) {
            item(contentType = "loading") { Loading(failed) { reload++ } }
            return@Page
        }
        if (s.libraries.isEmpty()) {
            item(contentType = "empty") { EmptyState(stringResource(R.string.stats_none), R.drawable.ic_insights) }
            return@Page
        }
        // (The figures a day are oldest first: the last ones are the most recent days.)
        fun List<Int>.last(n: Int) = takeLast(n).sum().toLong()
        val periods = listOf(7 to R.string.stats_last_7, 30 to R.string.stats_last_30)
        group(null, periods.size + 1, id = "periods") { i, shapes ->
            if (i < periods.size) {
                val (n, label) = periods[i]
                FiguresItem(stringResource(label), listOf(
                    s.downloadsByDay.last(n) to R.string.stat_downloads,
                    s.likesByDay.last(n) to R.string.stat_likes,
                    s.followersByDay.last(n) to R.string.stats_new_followers,
                ), shapes)
            } else FiguresItem(stringResource(R.string.stats_total), listOf(
                s.downloads to R.string.stat_downloads,
                s.likes.toLong() to R.string.stat_likes,
                s.followers.toLong() to R.string.stat_followers,
                s.keeps.toLong() to R.string.stats_keeps,
                s.up.toLong() to R.string.review_figure_up,
                s.down.toLong() to R.string.review_figure_down,
                s.reviews.toLong() to R.string.stats_reviews,
            ), shapes)
        }
        val libs = s.libraries.sortedByDescending { it.downloads }
        group(librariesHeader, libs.size, key = { libs[it].id }, id = "libraries") { i, shapes ->
            val l = libs[i]
            val c = MaterialTheme.colorScheme
            FiguresItem(l.name, listOf(
                l.downloads to R.string.stat_downloads,
                l.likes.toLong() to R.string.stat_likes,
                l.up.toLong() to R.string.review_figure_up,
                l.down.toLong() to R.string.review_figure_down,
            ), shapes, labels = if (!l.private && !l.hidden) null else ({
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.Space50)) {
                    if (l.private) StatusLabel(stringResource(R.string.stats_private), c.tertiaryContainer, c.onTertiaryContainer)
                    if (l.hidden) StatusLabel(stringResource(R.string.community_hidden), c.errorContainer, c.onErrorContainer)
                }
            }), onClick = { CommunityLibraryActivity.open(ctx, l.id, source, l.name) })
        }
    }
}

@Composable
internal fun CommunityAdminsScreen(nav: Nav) {
    val ctx = LocalContext.current
    val res = LocalResources.current
    val source = remember { Community.current(ctx) }
    val login = remember(source) { source?.let { Community.login(ctx, it) } }
    if (source == null || login == null) {
        LaunchedEffect(Unit) { nav.back?.invoke() }
        return
    }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var reload by remember { mutableIntStateOf(0) }
    var data by remember { mutableStateOf<Pair<Boolean, List<Community.Admin>>?>(null) }
    var failed by remember { mutableStateOf(false) }
    // (An admin whose sign-in here is older than the server allows for admin pages: signed in anew, it opens.)
    var reauth by remember { mutableStateOf(false) }
    var dialog by rememberSaveable { mutableStateOf<String?>(null) }
    var target by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(reload) {
        failed = false
        withContext(Dispatchers.IO) { runCatching { Community.admins(ctx, source) } }
            .onSuccess {
                data = it
                reauth = false
            }
            .onFailure { e ->
                val code = (e as? Community.ApiException)?.code
                // (No longer an admin: nothing here for them.)
                when (code) {
                    "not_admin", "signed_out" -> nav.back?.invoke()
                    "admin_reauth" -> reauth = true
                    else -> failed = data == null
                }
            }
    }
    fun message(text: String) = scope.launch {
        snackbar.currentSnackbarData?.dismiss()
        snackbar.showSnackbar(text, withDismissAction = true, duration = SnackbarDuration.Long)
    }
    val signIn = rememberSignIn(source, onError = { message(communityError(res, it)) }) { reload++ }
    fun run(done: String, block: () -> Unit) = scope.launch {
        withContext(Dispatchers.IO) { runCatching(block) }
            .onSuccess {
                reload++
                message(done)
            }.onFailure { message(communityError(res, it)) }
    }
    Page(title = stringResource(R.string.me_admins), onBack = nav.back, snackbar = snackbar) {
        val d = data
        if (d == null) {
            item(contentType = "loading") {
                if (reauth) EmptyState(stringResource(R.string.admin_reauth_page), R.drawable.ic_account_circle) {
                    FilledTonalButton(shapes = ButtonDefaults.shapes(), enabled = !signIn.waiting, onClick = signIn.start) {
                        Text(stringResource(R.string.community_sign_in))
                    }
                } else Loading(failed) { reload++ }
            }
            return@Page
        }
        val (canAppoint, admins) = d
        group(null, admins.size, key = { admins[it].login.lowercase() }, id = "admins") { i, shapes ->
            val a = admins[i]
            val c = MaterialTheme.colorScheme
            val pending = a.appointed && a.accepted == 0L
            val actions = if (!canAppoint || a.role == "owner") emptyList() else listOf(
                Triple(if (pending) R.string.admins_withdraw else R.string.admins_revoke, R.drawable.ic_person_remove) {
                    target = a.login
                    dialog = "revoke"
                })
            SegmentedListItem(
                verticalAlignment = listItemAlignment(),
                shapes = shapes,
                colors = segmentedColors(),
                leadingContent = { Monogram("@" + a.login, LIST_AVATAR) },
                supportingContent = {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.Space50), verticalArrangement = Arrangement.spacedBy(Spacing.Space50)) {
                        if (pending) StatusLabel(stringResource(R.string.admins_pending), c.tertiaryContainer, c.onTertiaryContainer)
                        else RoleLabel(a.role)
                    }
                },
                trailingContent = if (actions.isEmpty()) null else ({ ActionsMenu(actions) }),
            ) { Text("@" + a.login) }
        }
        // The owner asks someone; an administrator (not the owner, whose title comes with the server) may give it up.
        val self = admins.firstOrNull { it.login.equals(login, ignoreCase = true) }
        val rows = buildList {
            if (canAppoint) add("invite")
            if (!canAppoint && self != null && self.role != "owner") add("resign")
        }
        group(null, rows.size, key = { rows[it] }, id = "actions") { i, shapes ->
            if (rows[i] == "invite") NavItem(R.drawable.ic_person_add, stringResource(R.string.admins_invite), null, shapes) { dialog = "invite" }
            else SegmentedListItem(
                onClick = { dialog = "resign" },
                shapes = shapes,
                colors = segmentedColors(),
                leadingContent = { Icon(painterResource(R.drawable.ic_person_remove), contentDescription = null, tint = MaterialTheme.colorScheme.error) },
            ) { Text(stringResource(R.string.admins_resign), color = MaterialTheme.colorScheme.error) }
        }
    }

    when (dialog) {
        "invite" -> TextInputDialog(
            title = stringResource(R.string.admins_invite),
            initial = "",
            confirm = stringResource(R.string.admins_invite_next),
            invalid = stringResource(R.string.admins_invite_invalid),
            message = stringResource(R.string.admins_invite_message),
            check = { t -> t.trim().removePrefix("@").takeIf { LOGIN_NAME.matches(it) } },
            onDismiss = { dialog = null },
            onConfirm = {
                target = it
                dialog = "invite_confirm"
            },
        )
        "invite_confirm" -> AlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text(stringResource(R.string.admins_invite_confirm_title, target)) },
            confirmButton = {
                TextButton(shapes = ButtonDefaults.shapes(), onClick = {
                    dialog = null
                    val who = target
                    run(res.getString(R.string.admins_invited, who)) { Community.appoint(ctx, source, who, "invite") }
                }) { Text(stringResource(R.string.admins_invite_send)) }
            },
            dismissButton = { TextButton(shapes = ButtonDefaults.shapes(), onClick = { dialog = null }) { Text(stringResource(android.R.string.cancel)) } },
        )
        "revoke" -> AlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text(stringResource(R.string.admins_revoke_title, target)) },
            confirmButton = {
                TextButton(shapes = ButtonDefaults.shapes(), onClick = {
                    dialog = null
                    val who = target
                    run(res.getString(R.string.admins_revoked, who)) { Community.appoint(ctx, source, who, "revoke") }
                }) { Text(stringResource(R.string.admins_revoke_confirm)) }
            },
            dismissButton = { TextButton(shapes = ButtonDefaults.shapes(), onClick = { dialog = null }) { Text(stringResource(android.R.string.cancel)) } },
        )
        "resign" -> AlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text(stringResource(R.string.admins_resign_title)) },
            text = { Text(stringResource(R.string.admins_resign_body)) },
            confirmButton = {
                TextButton(shapes = ButtonDefaults.shapes(), onClick = {
                    dialog = null
                    scope.launch {
                        withContext(Dispatchers.IO) { runCatching { Community.answerAppointment(ctx, source, "resign") } }
                            .onSuccess { nav.back?.invoke() }.onFailure { message(communityError(res, it)) }
                    }
                }) { Text(stringResource(R.string.admins_resign_confirm)) }
            },
            dismissButton = { TextButton(shapes = ButtonDefaults.shapes(), onClick = { dialog = null }) { Text(stringResource(android.R.string.cancel)) } },
        )
    }
}

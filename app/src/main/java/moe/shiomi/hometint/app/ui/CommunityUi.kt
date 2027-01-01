// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package moe.shiomi.hometint.app.ui

import android.content.Intent
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndSelectAll
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.shiomi.hometint.R
import moe.shiomi.hometint.app.CommunityFeature
import moe.shiomi.hometint.app.data.Community
import moe.shiomi.hometint.app.data.Previews
import moe.shiomi.hometint.app.data.UiTasks
import moe.shiomi.hometint.app.data.Wishes
import moe.shiomi.hometint.app.data.WorkJob
import moe.shiomi.hometint.format.Safe
import moe.shiomi.hometint.format.Versions
import moe.shiomi.hometint.format.bestEffort

/** What went wrong, in words for the user (codes as in docs/COMMUNITY.md §4). */
fun communityError(res: android.content.res.Resources, e: Throwable): String = res.getString(
    when {
        e is Community.MismatchException -> R.string.community_mismatch
        // (No browser to sign in with.)
        e is android.content.ActivityNotFoundException -> R.string.page_open_failed
        e is Community.ApiException -> when (e.code) {
            "signed_out" -> R.string.err_signed_out
            "no_license" -> R.string.err_no_license
            "no_info", "no_name" -> R.string.err_incomplete
            "no_icons" -> R.string.import_no_icons
            "unsafe_paths" -> R.string.unsafe_zip
            "not_a_zip" -> R.string.import_failed
            "too_large" -> R.string.err_too_large
            "quota" -> R.string.err_quota
            "rate_limited" -> R.string.err_rate_limited
            "duplicate" -> R.string.err_duplicate
            "not_owner" -> R.string.err_not_owner
            "not_found" -> R.string.err_not_found
            "bad_link" -> R.string.homepage_invalid
            "bad_image" -> R.string.support_image_failed
            "bad_address" -> R.string.support_address_invalid
            "login_denied", "login_github", "login_mismatch", "update_required", "expired" -> R.string.community_sign_in_failed
            "elsewhere" -> R.string.community_sign_in_elsewhere
            "banned" -> R.string.err_banned
            "account_deleting" -> R.string.err_account_deleting
            "version_not_higher" -> R.string.err_version_not_higher
            "private_used_up" -> R.string.err_private_used_up
            "taken_down" -> R.string.err_taken_down
            "admin_reauth" -> R.string.err_admin_reauth
            "already_appealed" -> R.string.err_already_appealed
            "appeal_closed" -> R.string.mod_appeal_closed
            "region_unsupported" -> R.string.err_region_unsupported
            "repo_not_found" -> R.string.err_repo_not_found
            "repo_not_yours" -> R.string.err_repo_not_yours
            "repo_private" -> R.string.err_repo_private
            "repo_linked" -> R.string.err_repo_linked
            "no_release" -> R.string.err_no_release
            "no_library_asset" -> R.string.err_no_library_asset
            "github_unavailable" -> R.string.err_github_unavailable
            "bad_email" -> R.string.err_bad_email
            "bad_contact" -> R.string.contact_invalid
            "avatar_locked" -> R.string.err_avatar_locked
            "self" -> R.string.err_self
            "own_library" -> R.string.err_own_library
            "owner" -> R.string.err_owner
            "not_downloaded" -> R.string.err_not_downloaded
            "already_admin" -> R.string.err_already_admin
            "too_long" -> R.string.err_too_long
            "wishes_off" -> R.string.err_wishes_off
            "feedback_off" -> R.string.err_feedback_off
            "too_much_feedback" -> R.string.err_too_much_feedback
            "already_wished" -> R.string.err_already_wished
            "too_many_wishes" -> R.string.err_too_many_wishes
            else -> R.string.err_server
        }
        else -> R.string.community_unavailable
    },
)

/** Sending the same again may still work after [e]: the connection, or a limit; not what the server refuses for good. */
fun mayStillWork(e: Throwable): Boolean = e !is Community.ApiException || e.code in setOf("rate_limited", "server_error", "too_long")

/** A community library being downloaded (UiTasks; one at a time, whichever page asked for it), by its catalog id behind it. */
internal const val LIBRARY_DOWNLOAD = "download:"

/** The pages whose download opens its preview once it is there, by the key it is held under: one closed meanwhile opens nothing. */
private val expecting = HashSet<String>()

/**
 * A community library got from a page about it (the catalog's own downloads also make icon packs): [running] is the one
 * being downloaded, [fraction] how far it is (negative: not known yet). [start] downloads library `id` of `source`, as the
 * catalog lists it (`entry`, looked up when null), and opens its import preview, where it is installed or updated.
 */
class LibraryDownload(val running: String?, val fraction: Float, val start: (source: String, id: String, entry: Community.Entry?) -> Unit)

/**
 * Large libraries asked about before they are downloaded over a metered network ([Community.asksFirst]), by the page that
 * asks: held outside it, so turning the phone keeps the question. Shown by [MeteredQuestion].
 */
internal object MeteredAsks {
    /** [entry] of [source]; [what]: what the page does with it, in its own words. */
    class Ask(val source: String, val entry: Community.Entry, val what: String = "")

    val open = androidx.compose.runtime.mutableStateMapOf<String, Ask>()
}

/** The question page [held] asks about a large library, if any ([MeteredAsks]); [download]: the user goes on. */
@Composable
internal fun MeteredQuestion(held: String, download: (MeteredAsks.Ask) -> Unit) {
    val activity = LocalActivity.current
    DisposableEffect(held) {
        onDispose { if (activity?.isChangingConfigurations != true) MeteredAsks.open.remove(held) }
    }
    val ask = MeteredAsks.open[held] ?: return
    AlertDialog(
        onDismissRequest = { MeteredAsks.open.remove(held) },
        title = { Text(stringResource(R.string.metered_title, ask.entry.title(LocalConfiguration.current.locales[0]))) },
        text = {
            // (The number and its unit stay on one line.)
            val size = android.text.format.Formatter.formatShortFileSize(LocalContext.current, ask.entry.size).replace(' ', '\u00a0')
            Text(stringResource(R.string.metered_body, size))
        },
        confirmButton = {
            TextButton(shapes = ButtonDefaults.shapes(), onClick = {
                MeteredAsks.open.remove(held)
                download(ask)
            }) { Text(stringResource(R.string.download)) }
        },
        dismissButton = {
            TextButton(shapes = ButtonDefaults.shapes(), onClick = { MeteredAsks.open.remove(held) }) { Text(stringResource(android.R.string.cancel)) }
        },
    )
}

/** The [LibraryDownload] of a page: its messages are held under [held] (HeldMessages, which the page shows); [failed]: what else the page does then. */
@Composable
fun rememberLibraryDownload(held: String, failed: (Throwable) -> Unit = {}): LibraryDownload {
    val app = LocalContext.current.applicationContext
    val locale = LocalConfiguration.current.locales[0]
    val activity = LocalActivity.current
    fun say(e: Throwable) = UiTasks.say(held,
        // (Signed out, the server may ask for an account beyond a day's downloads; or the session ended.)
        if (signedOut(e)) UiTasks.Message({ it.getString(R.string.community_sign_in_to_download) }, action = R.string.community_sign_in_short,
            act = { UiTasks.opens[held] = CommunityFeature.signInIntent(app) }, dismissible = true)
        else UiTasks.Message({ communityError(it, e) }, dismissible = true))
    OpenHeld(held, ::say)
    DisposableEffect(held) {
        onDispose {
            if (activity?.isChangingConfigurations != true) {
                expecting -= held
                UiTasks.opens.remove(held)
            }
        }
    }
    val running = UiTasks.running.entries.firstOrNull { it.key.startsWith(LIBRARY_DOWNLOAD) }
    fun start(source: String, id: String, entry: Community.Entry?, sure: Boolean = false) {
        if (!CommunityFeature.enabled || UiTasks.running.keys.any { it.startsWith(LIBRARY_DOWNLOAD) }) return
        if (entry != null && !sure && Community.asksFirst(app, entry)) {
            MeteredAsks.open[held] = MeteredAsks.Ask(source, entry)
            return
        }
        expecting += held
        UiTasks.start(LIBRARY_DOWNLOAD + id, { report ->
            // (Goes on when HomeTint is left. Whole percents: the bar doesn't need more.)
            WorkJob.during(app) {
                val e = entry ?: Community.library(app, source, id)
                // (Only now known to be large: asked about first.)
                if (entry == null && Community.asksFirst(app, e)) return@during e to null
                val f = Community.download(app, source, e) { p -> report(UiTasks.Progress(fraction = (p * 100).toInt() / 100f)) }
                e to ImportPreviewActivity.intent(app, Community.uriOf(app, f), e.title(locale), e.id, e.owner, e.ownerName, e.ownerAvatar)
            }
        }) { r ->
            if (expecting.remove(held)) r.onSuccess { (e, preview) ->
                if (preview != null) UiTasks.opens[held] = preview else MeteredAsks.open[held] = MeteredAsks.Ask(source, e)
            }.onFailure {
                say(it)
                failed(it)
            }
        }
    }
    MeteredQuestion(held) { start(it.source, it.entry.id, it.entry, sure = true) }
    return LibraryDownload(running?.key?.removePrefix(LIBRARY_DOWNLOAD), running?.value?.fraction ?: -1f) { source, id, entry -> start(source, id, entry) }
}

/**
 * What library [e]'s page has a button for: installing it, or updating it when no copy here ([local]: their versions) is as
 * new; null for neither. Someone else's that isn't public has none ([mine]: the user's own).
 */
internal fun getLabel(e: Community.Entry, local: List<String>, mine: Boolean): Int? = when {
    !mine && (e.hidden || e.private) -> null
    local.isEmpty() -> R.string.install
    local.none { it == e.version || (Versions.compare(it, e.version) ?: -1) >= 0 } -> R.string.update_library
    else -> null
}

/**
 * Signing out at a source, asked first: [start] opens a dialog saying what signing out means; once confirmed the
 * page shows the user signed out ([pending]) while the session ends, then [done] runs. [now]: without asking (a
 * button that already says it signs out).
 */
class SignOut(val pending: Boolean, val start: () -> Unit, val now: () -> Unit)

@Composable
fun rememberSignOut(source: String?, done: () -> Unit): SignOut {
    val app = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var pending by remember { mutableStateOf<String?>(null) }
    var asking by rememberSaveable { mutableStateOf(false) }
    val onDone by rememberUpdatedState(done)
    fun signOut(s: String) {
        if (pending != null) return
        pending = s
        scope.launch {
            // (Not cut short when the page closes meanwhile.)
            withContext(NonCancellable + Dispatchers.IO) { Community.logout(app, s) }
            pending = null
            onDone()
        }
    }
    if (asking && source != null) {
        AlertDialog(
            onDismissRequest = { asking = false },
            title = { Text(stringResource(R.string.community_sign_out_title)) },
            text = { Text(stringResource(R.string.community_sign_out_body)) },
            confirmButton = {
                TextButton(shapes = ButtonDefaults.shapes(), onClick = {
                    asking = false
                    signOut(source)
                }) { Text(stringResource(R.string.community_sign_out)) }
            },
            dismissButton = { TextButton(shapes = ButtonDefaults.shapes(), onClick = { asking = false }) { Text(stringResource(android.R.string.cancel)) } },
        )
    }
    return SignOut(pending != null, start = { if (source != null && pending == null) asking = true }, now = { source?.let(::signOut) })
}

/**
 * A short state under a list item ("Installed", "Only you until …"): label medium text on a tonal container, small
 * shape. Material 3 has no static label component; this is HomeTint's for states that must stand out.
 */
@Composable
fun StatusLabel(text: String, container: androidx.compose.ui.graphics.Color, content: androidx.compose.ui.graphics.Color) {
    androidx.compose.material3.Surface(shape = MaterialTheme.shapes.small, color = container, contentColor = content) {
        Text(text, style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(horizontal = Spacing.Space100, vertical = Spacing.Space25))
    }
}

/**
 * Signing in at a source: [start] opens the server's sign-in page in the browser (GitHub confirms there); the browser
 * then comes back to this app ([SignInReturnActivity]), which finishes it and posts the result here. Meanwhile the
 * request is polled only to notice a refusal or the deadline. [signedIn] gets the GitHub user name. The request
 * survives rotation and the trip to the browser. The first sign-in at a source asks first, wherever it starts: what the
 * server keeps and where (its privacy policy; PIPL's separate consent to a transfer abroad).
 *
 * [waiting] from the click until it ends; [busy] only while its page isn't open yet. Come back from the browser without
 * having signed in, [start] starts anew.
 */
class SignIn(val waiting: Boolean, val busy: Boolean, val start: () -> Unit)

@Composable
fun rememberSignIn(source: String?, onError: (Throwable) -> Unit, signedIn: (String) -> Unit): SignIn {
    val ctx = LocalContext.current
    var request by rememberSaveable { mutableStateOf<String?>(null) }
    // The sign-in this one took the place of: the browser may still come back with it.
    var before by rememberSaveable { mutableStateOf<String?>(null) }
    var interval by rememberSaveable { mutableLongStateOf(2000L) }
    var until by rememberSaveable { mutableLongStateOf(0L) }
    var starting by remember { mutableStateOf(false) }
    var asking by rememberSaveable { mutableStateOf(false) }
    val req = request
    // The result the return link posted (also when it arrived while this page was gone).
    LaunchedEffect(source) {
        Community.loginResults.collect { r ->
            if (r == null || source == null || r.source != source) return@collect
            // (Another sign-in's result, while this one waits: left for its own page.)
            if (request != null && r.request != request && !(r.request == before && r.login != null)) return@collect
            Community.loginResults.value = null
            request = null
            if (r.login != null) signedIn(r.login) else if (r.error != null) onError(r.error)
        }
    }
    LaunchedEffect(req, source) {
        if (req == null || source == null) return@LaunchedEffect
        while (System.currentTimeMillis() < until) {
            delay(interval)
            val r = withContext(Dispatchers.IO) { runCatching { Community.pollLogin(source, req) } }
            r.onFailure {
                // (Not reached: while the browser is in front the system may cut this app off the network (ColorOS
                // does). The sign-in goes on in the browser and comes back by its link: asked again later, nothing said.)
                if (it !is Community.ApiException) return@onFailure
                // (Gone after the code was traded: the result comes through loginResults.)
                if (it.code == "expired" && Community.login(ctx, source) != null) return@LaunchedEffect
                request = null
                onError(it)
                return@LaunchedEffect
            }
        }
        request = null
        onError(Community.ApiException("expired", 410))
    }
    /** Opens the sign-in page from page [p]; without an app to open it in, the sign-in ends here (it could only expire). */
    fun browse(p: android.content.Context, url: String) {
        // (A task of its own, for browsers that would open inside this one: they would stay on top of the page after it.)
        runCatching { p.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.onFailure {
            request = null
            onError(it)
        }
    }
    fun begin() {
        if (source == null || starting || request != null) return
        starting = true
        // (Started from a click: the coroutine of the page that asked runs it. The page is held weakly: the request can
        // take until its timeout, and a page closed by then opens no browser.)
        val app = ctx.applicationContext
        val page = java.lang.ref.WeakReference(ctx)
        Thread {
            val r = runCatching { Community.startLogin(app, source) }
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                starting = false
                r.onSuccess { s ->
                    interval = s.interval
                    until = s.expiresAt
                    request = s.request
                    page.get()?.let { p -> browse(p, s.url) }
                }.onFailure(onError)
            }
        }.start()
    }
    if (asking && source != null) ConsentDialog(source, onDismiss = { asking = false }) { version ->
        asking = false
        Community.consent(ctx, source, version)
        begin()
    }
    return SignIn(waiting = req != null || starting || asking, busy = starting || asking) {
        if (source == null || starting) return@SignIn
        // (Under way: back from the browser without having signed in. A new one, as the server lets only the browser that
        // opened a sign-in's page first go on with it. Agreed to its policy already.)
        if (request != null) {
            before = request
            request = null
            return@SignIn begin()
        }
        // (The dialog asks the server which version is in force; agreed to it already, the sign-in goes straight on.)
        asking = true
    }
}

/** Asked before the first sign-in at [source]: what it keeps and where, with a link to its privacy policy. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ConsentDialog(source: String, signIn: Boolean = true, onDismiss: () -> Unit, onAgree: (version: String) -> Unit) {
    val ctx = LocalContext.current
    // Who runs the server and where it keeps data, as it says itself (PIPL Art. 39); the age asked (docs/PRIVACY.md §11).
    var attempt by remember { mutableIntStateOf(0) }
    val asked by androidx.compose.runtime.produceState<Result<Community.Info?>?>(null, source, attempt) {
        value = null
        value = withContext(Dispatchers.IO) { runCatching { Community.info(source) } }
    }
    val info = asked?.getOrNull()
    var adult by rememberSaveable { mutableStateOf(false) }
    // (Agreed to this version already: nothing to ask.)
    val already = asked?.isSuccess == true && Community.consented(ctx, source, info?.policies.orEmpty())
    LaunchedEffect(already) { if (already && signIn) onAgree(info?.policies.orEmpty()) }
    // (Agreed before, most likely to this version: the dialog only shows once it is known that it has to.)
    if ((already && signIn) || (asked == null && attempt == 0 && Community.consented(ctx, source))) return
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.community_consent_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(Spacing.Space200)) {
                Text(stringResource(R.string.community_consent_body))
                val i = info
                when {
                    asked == null -> LoadingIndicator(Modifier.size(Spacing.Space300))
                    // (Not reached: nothing to agree to yet.)
                    asked?.isFailure == true -> Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Text(stringResource(R.string.community_unavailable), color = MaterialTheme.colorScheme.error, modifier = Modifier.weight(1f))
                        TextButton(shapes = ButtonDefaults.shapes(), onClick = { attempt++ }) { Text(stringResource(R.string.retry)) }
                    }
                    // (Not offered where the user is: said plainly; the policies stay readable below.)
                    i != null && !i.available -> Text(stringResource(R.string.err_region_unsupported), color = MaterialTheme.colorScheme.error)
                    // (A server from before it could say who runs it: its privacy policy, linked below, does.)
                    i != null -> {
                        // (Who runs it, then how to reach them, on lines of their own.)
                        val who = lines(i.operator, i.contact)
                        val where = i.location.ifEmpty { null }?.let { java.util.Locale.Builder().setRegion(it).build().displayCountry }
                        val text = lines(who.ifEmpty { null }?.let { stringResource(R.string.community_consent_who, it) },
                            where?.let { stringResource(R.string.community_consent_where, it) })
                        if (text.isNotEmpty()) Text(text)
                    }
                }
                PolicyLinks(source, R.string.community_consent_terms)
                Row(
                    Modifier.fillMaxWidth().heightIn(min = Spacing.Space600)
                        .toggleable(value = adult, role = androidx.compose.ui.semantics.Role.Checkbox, onValueChange = { adult = it }),
                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                ) {
                    androidx.compose.material3.Checkbox(checked = adult, onCheckedChange = null)
                    Text(stringResource(R.string.community_age_confirm), modifier = Modifier.padding(start = Spacing.Space150))
                }
            }
        },
        confirmButton = {
            TextButton(shapes = ButtonDefaults.shapes(), enabled = adult && asked?.isSuccess == true && info?.available != false, onClick = { onAgree(info?.policies.orEmpty()) }) {
                Text(stringResource(if (signIn) R.string.community_consent_agree else R.string.community_policies_agree))
            }
        },
        dismissButton = { TextButton(shapes = ButtonDefaults.shapes(), onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) } },
    )
}

/**
 * [text] with the Usage Policy and the privacy policy of [source] as links in it (%1$s and %2$s), opened in the
 * browser.
 */
@Composable
fun PolicyLinks(source: String, text: Int) {
    val ctx = LocalContext.current
    val link = androidx.compose.ui.text.TextLinkStyles(androidx.compose.ui.text.SpanStyle(
        color = MaterialTheme.colorScheme.primary, textDecoration = androidx.compose.ui.text.style.TextDecoration.Underline))
    val rules = stringResource(R.string.community_rules)
    val policy = stringResource(R.string.community_privacy)
    val whole = stringResource(text, "\u0001", "\u0002")
    Text(androidx.compose.ui.text.buildAnnotatedString {
        for (part in whole.split(Regex("(?=[\u0001\u0002])|(?<=[\u0001\u0002])"))) {
            when (part) {
                "\u0001" -> withLink(androidx.compose.ui.text.LinkAnnotation.Clickable("rules", link) {
                    bestEffort { ctx.startActivity(Intent(Intent.ACTION_VIEW, (source.trimEnd('/') + "/rules").toUri())) }
                }) { append(rules) }
                "\u0002" -> withLink(androidx.compose.ui.text.LinkAnnotation.Clickable("privacy", link) {
                    bestEffort { ctx.startActivity(Intent(Intent.ACTION_VIEW, (source.trimEnd('/') + "/privacy").toUri())) }
                }) { append(policy) }
                else -> append(part)
            }
        }
    })
}

/** Choosing the source: one row per source (the added ones can be removed), and adding one by its address. */
@Composable
fun SourceDialog(sources: List<String>, selected: String?, builtIn: String?, onDismiss: () -> Unit, onAdd: () -> Unit, onRemove: (String) -> Unit, onSelect: (String) -> Unit) {
    var choice by rememberSaveable { mutableStateOf(selected) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.community_source)) },
        text = {
            Column(Modifier.selectableGroup().verticalScroll(rememberScrollState())) {
                sources.forEach { s ->
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = Spacing.Space700)
                            .selectable(selected = s == choice, role = Role.RadioButton, onClick = { choice = s }),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = s == choice, onClick = null)
                        Column(Modifier.weight(1f).padding(start = Spacing.Space150)) {
                            Text(s.removePrefix("https://").removeSuffix("/"), style = MaterialTheme.typography.bodyLarge)
                            if (s != builtIn) Text(stringResource(R.string.community_third_party), style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (s != builtIn) {
                            TooltipIconButton(R.drawable.ic_delete, stringResource(R.string.delete)) { onRemove(s) }
                        }
                    }
                }
                // (A row as the others, its icon where they have their radio button.)
                androidx.compose.foundation.layout.Row(
                    Modifier.fillMaxWidth().heightIn(min = Spacing.Space700).clickable(role = Role.Button, onClick = onAdd),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ListIcon(R.drawable.ic_add)
                    Text(stringResource(R.string.community_add_source), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(start = Spacing.Space150))
                }
            }
        },
        confirmButton = {
            val c = choice
            TextButton(shapes = ButtonDefaults.shapes(), enabled = c != null && c != selected, onClick = { if (c != null) onSelect(c) }) {
                Text(stringResource(R.string.select))
            }
        },
        dismissButton = { TextButton(shapes = ButtonDefaults.shapes(), onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) } },
    )
}

/** Reasons a library can be reported for (the server's codes) and their labels. */
private val REPORT_REASONS = listOf(
    "copyright" to R.string.reason_copyright,
    "inappropriate" to R.string.reason_inappropriate,
    "broken" to R.string.reason_broken,
    "other" to R.string.reason_other,
)

/** Reasons an author's profile can be reported for: its texts, its picture (only while one is shown), anything else. */
val PROFILE_REPORT_REASONS = listOf(
    "inappropriate" to R.string.reason_inappropriate,
    "avatar" to R.string.reason_avatar,
    "other" to R.string.reason_other,
)

/**
 * Reporting a library: the reason (radio buttons, as a single-choice dialog), and details in the reporter's own words
 * (several lines; needed for "Other", which says nothing by itself). [draft]: the reason and details of a report that
 * couldn't be sent.
 */
@Composable
fun ReportDialog(
    title: String? = null,
    reasons: List<Pair<String, Int>> = REPORT_REASONS,
    draft: Pair<String, String>? = null,
    onDismiss: () -> Unit,
    onReport: (reason: String, note: String) -> Unit,
) {
    var reason by rememberSaveable { mutableStateOf(draft?.first) }
    val note = rememberTextFieldState(draft?.second.orEmpty())
    val text = Safe.text(note.text.toString(), moe.shiomi.hometint.format.Limits.DESCRIPTION_MAX, multiline = true)
    val missing = reason == "other" && text.isEmpty()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title ?: stringResource(R.string.community_report_reason)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Column(Modifier.selectableGroup()) {
                    reasons.forEach { (code, label) ->
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = Spacing.Space700)
                                .selectable(selected = reason == code, role = Role.RadioButton, onClick = { reason = code }),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = reason == code, onClick = null)
                            Text(stringResource(label), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(start = Spacing.Space150))
                        }
                    }
                }
                OutlinedTextField(
                    state = note,
                    label = { Text(stringResource(R.string.community_report_note)) },
                    isError = missing && note.text.isNotEmpty(),
                    supportingText = if (missing) ({ Text(stringResource(R.string.community_report_note_needed)) }) else null,
                    lineLimits = TextFieldLineLimits.MultiLine(minHeightInLines = 2, maxHeightInLines = 5),
                    modifier = Modifier.fillMaxWidth().padding(top = Spacing.Space100),
                )
            }
        },
        confirmButton = {
            val r = reason
            TextButton(shapes = ButtonDefaults.shapes(), enabled = r != null && !missing, onClick = { if (r != null) onReport(r, text) }) {
                Text(stringResource(R.string.community_report))
            }
        },
        dismissButton = { TextButton(shapes = ButtonDefaults.shapes(), onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) } },
    )
}

/** Declining a wish or feedback ([title]): why, if the author wants to say. */
@Composable
internal fun DeclineDialog(title: Int, onDismiss: () -> Unit, onDecline: (reason: String) -> Unit) = TextInputDialog(
    title = stringResource(title), initial = "", confirm = stringResource(android.R.string.ok), message = stringResource(R.string.answer_reason),
    invalid = stringResource(R.string.err_too_long), multiline = true, check = { t -> Safe.text(t, Wishes.REASON_MAX + 1).trim().takeIf { it.length <= Wishes.REASON_MAX } },
    onDismiss = onDismiss,
) {
    onDismiss()
    onDecline(it)
}

/** Reporting what an author said when they declined. */
@Composable
internal fun ReasonReport(onDismiss: () -> Unit, onReport: (reason: String, note: String) -> Unit) = ReportDialog(
    title = stringResource(R.string.report_reason), reasons = listOf("inappropriate" to R.string.reason_inappropriate, "other" to R.string.reason_other), onDismiss = onDismiss,
) { reason, note ->
    onDismiss()
    onReport(reason, note)
}

/**
 * One line of text in a dialog. [check] turns the input into the value to keep (null: not acceptable, with [invalid]
 * shown once something is typed); Done confirms.
 */
@Composable
fun TextInputDialog(
    title: String,
    initial: String,
    confirm: String,
    invalid: String? = null,
    url: Boolean = false,
    multiline: Boolean = false,
    /** Said above the field (what to write, what follows). */
    message: String? = null,
    /** Only its buttons close it (not a tap outside or Back): for text that would be a loss. */
    sticky: Boolean = false,
    onChange: (String) -> Unit = {},
    check: (String) -> String?,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    val field = rememberTextFieldState()
    var filled by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (!filled) field.setTextAndSelectAll(initial)
        filled = true
    }
    val raw = field.text.toString()
    val value = check(raw)
    LaunchedEffect(raw) { if (filled) onChange(raw) }
    AlertDialog(
        onDismissRequest = { if (!sticky) onDismiss() },
        properties = androidx.compose.ui.window.DialogProperties(dismissOnClickOutside = !sticky, dismissOnBackPress = !sticky),
        title = { Text(title) },
        text = {
            val focus = remember { FocusRequester() }
            // (Scrolls: a long message above the keyboard would leave the field no room.)
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(Spacing.Space200)) {
            if (message != null) Text(message)
            OutlinedTextField(
                state = field,
                lineLimits = if (multiline) TextFieldLineLimits.MultiLine(minHeightInLines = 2, maxHeightInLines = 6) else TextFieldLineLimits.SingleLine,
                isError = value == null && raw.isNotBlank() && invalid != null,
                supportingText = if (value == null && raw.isNotBlank() && invalid != null) ({ Text(invalid) }) else null,
                // (Several lines: Enter starts a new one; the button confirms.)
                keyboardOptions = KeyboardOptions(
                    imeAction = if (multiline) ImeAction.Default else ImeAction.Done,
                    keyboardType = if (url) KeyboardType.Uri else KeyboardType.Text,
                ),
                onKeyboardAction = { default -> if (multiline) default() else value?.let(onConfirm) },
                modifier = Modifier.focusRequester(focus),
            )
            }
            LaunchedEffect(Unit) { focus.requestFocus() }
        },
        confirmButton = {
            TextButton(shapes = ButtonDefaults.shapes(), enabled = value != null, onClick = { value?.let(onConfirm) }) { Text(confirm) }
        },
        dismissButton = { TextButton(shapes = ButtonDefaults.shapes(), onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) } },
    )
}

/**
 * Linking a GitHub repository: the user's own public repositories (as GitHub shows them to anyone; already linked ones
 * can't be chosen), what linking lets the server do, and what a repository must hold. [onLink] gets "owner/name".
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun RepoPickerDialog(source: String, title: String, onDismiss: () -> Unit, onLink: (String) -> Unit) {
    val ctx = LocalContext.current
    val resources = LocalResources.current
    var attempt by remember { mutableIntStateOf(0) }
    val repos by androidx.compose.runtime.produceState<Result<List<Community.GithubRepo>>?>(null, source, attempt) {
        value = null
        value = withContext(Dispatchers.IO) { runCatching { Community.myRepos(ctx, source) } }
    }
    var choice by rememberSaveable { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(Spacing.Space200)) {
                Text(stringResource(R.string.repo_authorize_body))
                Text(stringResource(R.string.repo_rules), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                val r = repos
                val failure = r?.exceptionOrNull()
                when {
                    r == null -> LoadingIndicator(Modifier.size(Spacing.Space300))
                    failure != null -> Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(communityError(resources, failure), color = MaterialTheme.colorScheme.error, modifier = Modifier.weight(1f))
                        TextButton(shapes = ButtonDefaults.shapes(), onClick = { attempt++ }) { Text(stringResource(R.string.retry)) }
                    }
                    r.getOrThrow().isEmpty() -> Text(stringResource(R.string.repo_none), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    else -> Column(Modifier.selectableGroup()) {
                        r.getOrThrow().forEach { repo ->
                            val free = repo.library == null
                            Row(
                                Modifier.fillMaxWidth().heightIn(min = Spacing.Space700)
                                    .selectable(selected = repo.name == choice, enabled = free, role = Role.RadioButton, onClick = { choice = repo.name }),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                RadioButton(selected = repo.name == choice, onClick = null, enabled = free)
                                Column(Modifier.weight(1f).padding(start = Spacing.Space150)) {
                                    Text(repo.name, style = MaterialTheme.typography.bodyLarge,
                                        color = if (free) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f))
                                    if (!free) Text(stringResource(R.string.repo_already), style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            val c = choice
            TextButton(shapes = ButtonDefaults.shapes(), enabled = c != null, onClick = { if (c != null) onLink(c) }) {
                Text(stringResource(R.string.repo_authorize))
            }
        },
        dismissButton = { TextButton(shapes = ButtonDefaults.shapes(), onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) } },
    )
}

/** m3 Lists: a leading avatar is 40 dp (md.comp.list.list-item.leading-avatar.size). */
val LIST_AVATAR = 40.dp

/**
 * A community user's picture ([avatar]: its id, from [source], the current one if not given), [size] square in a
 * circle; their [Monogram] while it loads, when it can't be had, or when they show none. Decorative, as the monogram:
 * their name is said next to it. Nothing is fetched while the community is switched off.
 */
@Composable
fun CommunityAvatar(shown: String, avatar: String?, size: Dp, style: TextStyle = MaterialTheme.typography.titleMedium, source: String? = null) {
    val ctx = LocalContext.current
    val px = with(LocalDensity.current) { size.roundToPx() }
    val current = remember(source) { if (source == null && CommunityFeature.enabled) Community.current(ctx) else null }
    val src = source ?: current
    fun key(id: String) = "avatar:$id:$px"
    val picture by produceState(avatar?.let { Previews.cached(key(it)) }?.asImageBitmap(), avatar, px, src) {
        if (avatar == null || src == null || !CommunityFeature.enabled) {
            value = null
            return@produceState
        }
        value = withContext(Dispatchers.IO) { Previews.load(key(avatar)) { Community.avatar(ctx.applicationContext, src, avatar, px) }?.asImageBitmap() }
    }
    val p = picture
    if (p != null) {
        Image(p, contentDescription = null, contentScale = ContentScale.Crop,
            modifier = Modifier.size(size).clip(CircleShape).clearAndSetSemantics {})
    } else Monogram(shown, size, style)
}

/** Cleaned single-line text up to [max] characters, or null when nothing is left. */
fun cleanLine(s: String, max: Int): String? = Safe.text(s, max).ifEmpty { null }

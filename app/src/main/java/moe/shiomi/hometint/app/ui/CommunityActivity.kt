// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package moe.shiomi.hometint.app.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuGroup
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenuPopup
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItemShapes
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.core.net.toUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.shiomi.hometint.BuildConfig
import moe.shiomi.hometint.R
import moe.shiomi.hometint.app.CommunityFeature
import moe.shiomi.hometint.app.data.Community
import moe.shiomi.hometint.app.data.Libraries
import moe.shiomi.hometint.app.data.LibraryUpdates
import moe.shiomi.hometint.app.data.Store
import moe.shiomi.hometint.app.data.UiTasks
import moe.shiomi.hometint.app.data.WorkJob
import moe.shiomi.hometint.format.RatingLevel
import moe.shiomi.hometint.format.Search
import moe.shiomi.hometint.format.Versions
import moe.shiomi.hometint.format.bestEffort

/**
 * The community libraries: a source's catalog, signing in with GitHub, the user's own uploads. With [EXTRA_OWNER], one
 * uploader's page instead: their libraries, how to support them, their GitHub account.
 */
class CommunityActivity : ComposeActivity() {
    override val dest get() = if (intent.getStringExtra(EXTRA_OWNER) == null) Dest.Community else null

    @Composable
    override fun Content() = CommunityFeature.Page(this) {
        CommunityScreen(ActivityNav(this), intent.getStringExtra(EXTRA_OWNER), intent.getBooleanExtra(EXTRA_SIGN_IN, false))
    }

    companion object {
        const val EXTRA_OWNER = "owner"
        /** Opened to sign in (from "sign in to download" elsewhere): signing in starts at once. */
        const val EXTRA_SIGN_IN = "sign_in"
    }
}

/** The community page's tabs. */
private const val TAB_LIBRARIES = 0
private const val TAB_AUTHORS = 1
private const val TAB_ME = 2

/** A GitHub user name as the community uses them (also in the address of their GitHub page). */
internal val LOGIN_NAME = Regex("[A-Za-z0-9](?:[A-Za-z0-9-]{0,37}[A-Za-z0-9])?")

/** What a large library asked about first ([MeteredAsks]) was wanted for: an icon pack of its own. */
private const val AS_PACK = "pack"

/**
 * Downloads of the community pages, by page ([heldKey]): what was [asked] for last, and once it is [done] how it went,
 * until the page has gone on with it (made anew meanwhile, turning the phone for example, it still does).
 */
private object Downloads {
    class Done(val entry: Community.Entry, val result: Result<Pair<java.io.File, Libraries.Inspection?>>)

    val asked = HashMap<String, String>()
    val done = androidx.compose.runtime.mutableStateMapOf<String, Done>()

    /** The page goes on with its download: it is over here. */
    fun take(page: String) {
        asked.remove(page)
        done.remove(page)
    }

    /** The page was closed for good. (What was read for an icon pack and not installed: its copy goes.) */
    fun forget(page: String) {
        asked.remove(page)
        done.remove(page)?.let(::drop)
    }

    fun drop(d: Done) {
        d.result.getOrNull()?.second?.let(Libraries::discard)
    }
}

@Composable
internal fun CommunityScreen(nav: Nav, owner: String? = null, signInFirst: Boolean = false) {
    if (owner != null && !LOGIN_NAME.matches(owner)) {
        LaunchedEffect(Unit) { nav.back?.invoke() }
        return
    }
    val ctx = LocalContext.current
    val resources = LocalResources.current
    val locale = LocalConfiguration.current.locales[0]
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    // Bumped to read sources, the account and the catalog again.
    var reload by remember { mutableIntStateOf(0) }
    // (Read again whenever the page comes back: the account and its uploads may have changed on another page.)
    val resumed = LocalResumeCount.current
    val sources = remember(reload, resumed) { Community.sources(ctx) }
    val source = remember(reload, resumed) { Community.current(ctx) }
    val signOut = rememberSignOut(source) { reload++ }
    val login = remember(reload, resumed, source) { source?.let { Community.login(ctx, it) } }.takeIf { !signOut.pending }
    val catalog by produceState<Result<Community.Catalog>?>(null, reload, source) {
        value = null
        value = source?.let { s -> withContext(Dispatchers.IO) { runCatching { Community.catalog(ctx, s) } } }
    }
    // (The last answer stays shown while it is asked again, unless it was another account's.)
    // (Why it couldn't be read, while there is no answer to show.)
    var meFailed by remember { mutableStateOf<Throwable?>(null) }
    val me by produceState<Community.Me?>(null, reload, resumed, source, login) {
        meFailed = null
        if (source == null || login == null || !value?.login.equals(login, ignoreCase = true)) value = null
        if (source != null && login != null) {
            val r = withContext(Dispatchers.IO) { runCatching { Community.me(ctx, source) } }
            r.onFailure { if (it is Community.ApiException && it.code == "signed_out") reload++ }
            r.onSuccess { CommunityNews.read(ctx, it, seen = true) }
            value = r.getOrNull() ?: value.takeIf { r.exceptionOrNull().let { e -> e !is Community.ApiException || e.code != "signed_out" } }
            meFailed = r.exceptionOrNull()
        }
    }
    var dialog by rememberSaveable { mutableStateOf<String?>(null) }
    // The entry a dialog is about (report, delete).
    var target by rememberSaveable { mutableStateOf<String?>(null) }
    var decisionId by rememberSaveable { mutableStateOf<String?>(null) }
    // (An appeal can be made once: what was typed is kept until it is sent.)
    var drafts by rememberSaveable { mutableStateOf<Map<String, String>>(HashMap()) }
    // A report that couldn't be sent: its reason and details, for the dialog it is sent from again.
    var reportDraft by rememberSaveable { mutableStateOf<Pair<String, String>?>(null) }
    // The download under way, outside the page (UiTasks): turning the phone doesn't lose it.
    val downloads = heldKey("downloads:" + owner.orEmpty())
    val download = UiTasks.running.entries.firstOrNull { it.key.startsWith(LIBRARY_DOWNLOAD) }
    val downloading = download?.key?.removePrefix(LIBRARY_DOWNLOAD)
    // The library whose uploader's ways to support them are shown.
    var supporting by rememberSaveable { mutableStateOf<String?>(null) }
    val progress = download?.value?.fraction?.coerceAtLeast(0f) ?: 0f
    val tick = Store.tick.intValue
    // The libraries here that are a catalog library: installed from it, or the one it was uploaded from.
    val locals = remember(tick, reload, resumed, source) {
        val s = source
        Store.config.libraries.flatMap { l ->
            listOfNotNull(l.community?.takeIf { s != null && Community.cameFrom(ctx, l) == s }, s?.let { Community.uploaded(ctx, l.id, it) }).distinct().map { it to l }
        }
            .groupBy({ it.first }, { it.second })
    }

    // Libraries here an icon pack was made of.
    val recordsTick = moe.shiomi.hometint.app.data.IconPackExport.recordsTick.intValue
    val packed by produceState(emptySet<String>(), recordsTick) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                (moe.shiomi.hometint.app.data.IconPackExport.records(ctx) + moe.shiomi.hometint.app.data.IconPackExport.pending(ctx))
                    .mapNotNullTo(HashSet()) { it.library }
            }.getOrDefault(emptySet())
        }
    }

    fun message(text: String) = scope.launch {
        snackbar.currentSnackbarData?.dismiss()
        snackbar.showSnackbar(text, withDismissAction = true, duration = SnackbarDuration.Long)
    }
    fun failed(e: Throwable) {
        // (Refused for what the page didn't know yet: asked again, so it shows what is.)
        if (e is Community.ApiException && e.code in setOf("signed_out", "banned", "already_appealed", "appeal_closed", "not_found")) reload++
        message(communityError(resources, e))
    }
    // (Opened from another page only to sign in: back there once signed in, which reads itself again.)
    val signIn = rememberSignIn(source, onError = ::failed) {
        reload++
        if (signInFirst) nav.back?.invoke()
    }
    // Signed in, and the policies changed since they were agreed to: asked again (declining signs out).
    val policies = me?.policies.orEmpty()
    var policiesAsked by rememberSaveable(source, policies) { mutableStateOf(false) }
    val policiesDue = login != null && source != null && policies.isNotEmpty() && !policiesAsked && !Community.consented(ctx, source, policies)
    // (The first time at a source, signing in asks first: rememberSignIn.)
    fun signInAsked() = signIn.start()
    // (Opened to sign in: once, unless already signed in.)
    var signInPending by rememberSaveable { mutableStateOf(signInFirst) }
    LaunchedEffect(source) {
        if (signInPending && source != null) {
            signInPending = false
            if (login == null) signInAsked()
        }
    }
    fun open(url: String?) {
        if (url != null) bestEffort { ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, url.toUri())) }
    }
    val privacy = catalog?.getOrNull()?.privacy ?: source?.let { "${it}privacy" }

    // Likes and kept libraries as the user sets them (shown at once; the server's answer follows).
    var liked by remember(me) { mutableStateOf(me?.liked.orEmpty()) }
    var kept by remember(me) { mutableStateOf(me?.favorites.orEmpty()) }
    var counts by remember(catalog) { mutableStateOf(mapOf<String, Int>()) }
    var sort by rememberSaveable { mutableStateOf("new") }
    // How many of the apps here each library has icons for (worked out on this device).
    val usable by produceState(emptyMap<String, Int>(), source, catalog) {
        if (source != null && catalog?.isSuccess == true) value = withContext(Dispatchers.IO) { runCatching { Community.usable(ctx, source) }.getOrDefault(emptyMap()) }
    }
    fun sorted(list: List<Community.Entry>): List<Community.Entry> = when (sort) {
        "likes" -> list.sortedByDescending { counts[it.id] ?: it.likes }
        "downloads" -> list.sortedByDescending { it.downloads }
        "rating" -> list.sortedByDescending { ratingScore(it.ratingUp, it.ratingDown) }
        "here" -> list.sortedWith(compareByDescending<Community.Entry> { usable[it.sha256] ?: 0 }.thenByDescending { it.updated })
        "name" -> list.sortedWith(compareBy(java.text.Collator.getInstance(locale)) { it.title(locale) })
        else -> list.sortedByDescending { it.updated }
    }
    var keptOnly by rememberSaveable { mutableStateOf(false) }
    // Only the libraries of authors the user follows.
    var followingOnly by rememberSaveable { mutableStateOf(false) }
    // The tab shown: the catalog, the authors or the user's account (opened to sign in: the account).
    var tab by rememberSaveable { mutableIntStateOf(if (signInFirst) TAB_ME else TAB_LIBRARIES) }
    var authorSort by rememberSaveable { mutableStateOf("popular") }
    var authorsSeen by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(tab) { if (tab == TAB_AUTHORS) authorsSeen = true }
    val authors by produceState<Result<List<Community.Author>>?>(null, reload, source, authorSort, authorsSeen) {
        value = null
        val s = source
        if (authorsSeen && s != null) value = withContext(Dispatchers.IO) { runCatching { Community.authors(ctx, s, authorSort) } }
    }
    val authorHaystacks = remember(authors) {
        authors?.getOrNull().orEmpty().associate { it.login to Search.haystack(listOf(it.login, "@" + it.login, it.name)) }
    }
    // An author's page: their libraries (for the dialogs and sheets about one of them), whether they show a picture.
    var authorEntries by remember { mutableStateOf(emptyList<Community.Entry>()) }
    var authorHasPicture by remember { mutableStateOf(false) }
    // The author's own ways to support them (their page, not one of their libraries), and whether they are shown.
    var authorSupport by remember { mutableStateOf(emptyList<moe.shiomi.hometint.app.data.PackSupport.Entry>()) }
    var supportingAuthor by rememberSaveable { mutableStateOf(false) }
    // A source being added that HomeTint doesn't run: asked about first.
    var pendingSource by rememberSaveable { mutableStateOf<String?>(null) }
    fun like(e: Community.Entry, on: Boolean) {
        val s = source ?: return
        if (login == null) return signInAsked()
        liked = if (on) liked + e.id else liked - e.id
        counts = counts + (e.id to ((counts[e.id] ?: e.likes) + if (on) 1 else -1).coerceAtLeast(0))
        scope.launch {
            withContext(Dispatchers.IO) { runCatching { Community.like(ctx, s, e.id, on) } }
                .onSuccess { n -> counts = counts + (e.id to n) }
                .onFailure {
                    liked = if (on) liked - e.id else liked + e.id
                    counts = counts - e.id
                    failed(it)
                }
        }
    }
    fun keep(e: Community.Entry, on: Boolean) {
        val s = source ?: return
        if (login == null) return signInAsked()
        kept = if (on) kept + e.id else kept - e.id
        scope.launch {
            withContext(Dispatchers.IO) { runCatching { Community.favorite(ctx, s, e.id, on) } }.onFailure {
                kept = if (on) kept - e.id else kept + e.id
                failed(it)
            }
        }
    }
    // The account: deleting it (once confirmed: it takes the user's libraries out of the catalog) takes effect at once,
    // with Undo while the server keeps it.
    /** Answers the site owner's invitation to be an administrator ("accept" or "decline"). */
    fun answerInvite(action: String) {
        val s = source ?: return
        scope.launch {
            withContext(Dispatchers.IO) { runCatching { Community.answerAppointment(ctx, s, action) } }
                .onSuccess {
                    reload++
                    message(resources.getString(if (action == "accept") R.string.admin_accepted else R.string.admin_declined))
                }.onFailure(::failed)
        }
    }
    fun deleteAccount() {
        val s = source ?: return
        scope.launch {
            withContext(Dispatchers.IO) { runCatching { Community.deleteAccount(ctx, s) } }.onSuccess { at ->
                reload++
                snackbar.currentSnackbarData?.dismiss()
                val text = resources.getString(R.string.community_deleting, java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM).format(java.util.Date(at)))
                val r = snackbar.showSnackbar(text, actionLabel = resources.getString(R.string.undo), duration = SnackbarDuration.Long)
                if (r == androidx.compose.material3.SnackbarResult.ActionPerformed) {
                    withContext(Dispatchers.IO) { runCatching { Community.restoreAccount(ctx, s) } }.onFailure(::failed)
                    reload++
                }
            }.onFailure(::failed)
        }
    }
    fun restoreAccount() {
        val s = source ?: return
        scope.launch {
            withContext(Dispatchers.IO) { runCatching { Community.restoreAccount(ctx, s) } }.onFailure(::failed)
            reload++
        }
    }
    val exportJson = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        val s = source ?: return@rememberLauncherForActivityResult
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            withContext(Dispatchers.IO) {
                runCatching {
                    // (The file picker made the file already, empty: taken away again when there is nothing to put in it.)
                    val json = runCatching { Community.export(ctx, s) }.onFailure { moe.shiomi.hometint.app.data.Convert.deleteIfEmpty(ctx, uri) }.getOrThrow()
                    moe.shiomi.hometint.app.data.Exports.document(ctx, uri, json.size.toLong()) { it.write(json) }
                }
            }.onSuccess { message(resources.getString(R.string.community_exported)) }.onFailure(::failed)
        }
    }

    /**
     * Downloads [e]; then this page ([Downloads]) opens its preview, or installs it as an icon pack ([asPack]). A large one
     * over a metered network is asked about first, unless the user is [sure].
     */
    fun fetch(s: String, e: Community.Entry, asPack: Boolean, sure: Boolean = false) {
        if (downloading != null) return
        if (!sure && Community.asksFirst(ctx, e)) {
            MeteredAsks.open[downloads] = MeteredAsks.Ask(s, e, if (asPack) AS_PACK else "")
            return
        }
        val app = ctx.applicationContext
        val title = e.title(locale)
        Downloads.asked[downloads] = e.id
        UiTasks.start(LIBRARY_DOWNLOAD + e.id, { report ->
            // (Goes on when HomeTint is left. Whole percents, as an upload's.)
            WorkJob.during(app) {
                val f = Community.download(app, s, e) { p -> report(UiTasks.Progress(fraction = (p * 100).toInt() / 100f)) }
                f to if (asPack) Libraries.inspectFile(app, f, title) else null
            }
        }) { r ->
            val d = Downloads.Done(e, r)
            if (Downloads.asked[downloads] == e.id) Downloads.done[downloads] = d else Downloads.drop(d)
        }
    }
    MeteredQuestion(downloads) { fetch(it.source, it.entry, asPack = it.what == AS_PACK, sure = true) }
    val done = Downloads.done[downloads]
    LaunchedEffect(done) {
        if (done == null) return@LaunchedEffect
        Downloads.take(downloads)
        val e = done.entry
        done.result.onSuccess { (f, inspection) ->
            if (inspection != null) {
                Libraries.Task.install(ctx, inspection, e.id, asPack = true)
                nav.open(Dest.IconPacks)
            } else ImportPreviewActivity.open(ctx, Community.uriOf(ctx, f), e.title(locale), e.id, e.owner, e.ownerName, e.ownerAvatar)
        }.onFailure {
            // (Signed out beyond what the server gives without an account: signing in goes on.)
            if (login == null && (it as? Community.ApiException)?.code == "signed_out") signInAsked() else failed(it)
        }
    }
    val activity = androidx.activity.compose.LocalActivity.current
    androidx.compose.runtime.DisposableEffect(downloads) {
        // (Closed for good: what is still being downloaded opens nothing any more.)
        onDispose { if (activity?.isChangingConfigurations != true) Downloads.forget(downloads) }
    }
    fun get(s: String, e: Community.Entry) = fetch(s, e, asPack = false)

    /**
     * Library [e] as an icon pack of its own: the copy here if there is one, else downloaded (checked as every download
     * is) and installed switched off first. The icon pack page shows how it goes.
     */
    fun getAsPack(s: String, e: Community.Entry) {
        locals[e.id]?.firstOrNull()?.let { l ->
            moe.shiomi.hometint.app.data.LibraryPacks.install(ctx, l.id)
            nav.open(Dest.IconPacks)
            return
        }
        if (!Libraries.Task.running) fetch(s, e, asPack = true)
    }

    // Opening the page checks for updates: libraries set to update by themselves install a newer version the catalog
    // now lists (the start page says so afterwards).
    LaunchedEffect(catalog) {
        if (catalog?.isSuccess == true) withContext(Dispatchers.IO) { bestEffort { LibraryUpdates.check(ctx.applicationContext, fetch = false) } }
    }

    val mineHeader = stringResource(R.string.community_mine)
    val catalogHeader = stringResource(R.string.libraries)
    fun date(ms: Long) = java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM).format(java.util.Date(ms))
    @Composable
    fun decisionTitle(d: Community.Decision) = when (d.kind) {
        "account" -> stringResource(R.string.mod_account_banned)
        "name" -> stringResource(R.string.mod_name_removed, d.name)
        "review" -> stringResource(R.string.mod_review_removed, d.name)
        "reply" -> stringResource(R.string.mod_reply_removed, d.name)
        else -> stringResource(R.string.mod_library_banned, d.name)
    }
    // (Banned: reading, downloading, appealing, exporting and deleting stay; the rest could only fail.)
    val banned = me?.banned == true
    @Composable
    fun decisionStatus(d: Community.Decision) = when (d.status) {
        "pending" -> stringResource(R.string.mod_appeal_pending)
        "upheld" -> stringResource(R.string.mod_appeal_upheld)
        "overturned" -> stringResource(R.string.mod_appeal_overturned)
        else -> if (d.canAppeal) stringResource(R.string.mod_appeal_until, date(d.appealUntil)) else stringResource(R.string.mod_appeal_closed)
    }
    // (One's own libraries taken down: labelled so, not "hidden after reports".)
    val takenDown = me?.decisions.orEmpty().filter { it.kind == "library" && it.standing }.map { it.library }.toSet()
    /** As an admin: [e] out of the catalog, with Undo. */
    fun adminHide(e: Community.Entry) {
        val s = source ?: return
        scope.launch {
            withContext(Dispatchers.IO) { runCatching { Community.adminHide(ctx, s, e.id, true) } }.onSuccess {
                reload++
                snackbar.currentSnackbarData?.dismiss()
                val r = snackbar.showSnackbar(resources.getString(R.string.admin_hidden, e.title(locale)), actionLabel = resources.getString(R.string.undo),
                    duration = SnackbarDuration.Long)
                if (r == androidx.compose.material3.SnackbarResult.ActionPerformed) {
                    withContext(Dispatchers.IO) { runCatching { Community.adminHide(ctx, s, e.id, false) } }.onFailure(::failed)
                    reload++
                }
            }.onFailure(::failed)
        }
    }
    fun setPrivate(e: Community.Entry, on: Boolean) {
        val s = source ?: return
        scope.launch {
            withContext(Dispatchers.IO) { runCatching { Community.setPrivate(ctx, s, e.id, on) } }
                .onSuccess { n ->
                    reload++
                    message(if (n.private) resources.getString(R.string.mine_made_private, n.title(locale), date(n.expires))
                    else resources.getString(R.string.mine_made_public, n.title(locale)))
                }.onFailure(::failed)
        }
    }

    /** Library [e]'s GitHub repository: asked for a new release now ("sync"), or unlinked. */
    fun repoAction(e: Community.Entry, what: String) {
        val s = source ?: return
        scope.launch {
            withContext(Dispatchers.IO) {
                runCatching { if (what == "sync") Community.syncRepo(ctx, s, e.id) else false.also { Community.unlinkRepo(ctx, s, e.id) } }
            }.onSuccess { updated ->
                if (what == "sync") message(resources.getString(if (updated) R.string.repo_updated else R.string.repo_up_to_date))
                reload++
            }.onFailure {
                failed(it)
                reload++
            }
        }
    }

    /**
     * One library, in the catalog (and its search) or among the user's uploads ([own]): tapped, it opens in the import
     * preview (every icon, its info, the apps it covers here; downloaded first); its other actions are in a menu.
     */
    @Composable
    fun LibraryRow(src: String, e: Community.Entry, shapes: ListItemShapes, own: Boolean = false) {
        val local = locals[e.id].orEmpty()
        // (A copy here as new as the catalog's, or newer: the user's own, not uploaded yet.)
        val upToDate = local.any { it.version == e.version || (Versions.compare(it.version, e.version) ?: -1) >= 0 }
        val busy = downloading == e.id
        val px = with(LocalDensity.current) { Spacing.Space700.roundToPx() }
        val actions = buildList<Triple<Int, Int, () -> Unit>> {
            val mine = login != null && e.owner.equals(login, ignoreCase = true)
            // Its page: figures, ratings and reviews (one's own too: answering them).
            if (!e.private || own) add(Triple(R.string.review_page, R.drawable.ic_reviews) { CommunityLibraryActivity.open(ctx, e.id, src, e.title(locale)) })
            if (e.wishes != null && mine && (own || !e.private)) add(Triple(R.string.wishes, R.drawable.ic_wand_stars) { WishPoolActivity.open(ctx, e.id) })
            else if (e.wishes == true && !mine && !banned) add(Triple(R.string.wish_make, R.drawable.ic_wand_stars) { WishActivity.open(ctx, src, e.id) })
            if (e.feedback != null && mine && (own || !e.private)) add(Triple(R.string.feedback, R.drawable.ic_feedback) { FeedbackInboxActivity.open(ctx, e.id) })
            else if (e.feedback == true && !mine && !banned) add(Triple(R.string.feedback_write, R.drawable.ic_feedback) { FeedbackWriteActivity.open(ctx, src, e.id) })
            val down = me?.decisions.orEmpty().lastOrNull { it.kind == "library" && it.standing && it.library == e.id }
            if (own) {
                if (down != null) add(Triple(R.string.mod_view_reason, R.drawable.ic_error) {
                    decisionId = down.id
                    dialog = "decision"
                })
                if (!banned) local.firstOrNull()?.let { l -> add(Triple(R.string.mine_update, R.drawable.ic_edit) { CommunityFeature.upload(ctx, l.id) }) }
                // (Taken down, who sees it changes nothing.)
                if (!banned && down == null) {
                    if (e.private) add(Triple(R.string.mine_make_public, R.drawable.ic_language) { setPrivate(e, false) })
                    else add(Triple(R.string.mine_make_private, R.drawable.ic_visibility_off) { setPrivate(e, true) })
                    // Its GitHub repository: checked now, or unlinked; or linked.
                    if (e.repo != null) {
                        add(Triple(R.string.repo_check, R.drawable.ic_sync) { repoAction(e, "sync") })
                        add(Triple(R.string.repo_unlink, R.drawable.ic_link) { repoAction(e, "unlink") })
                    } else add(Triple(R.string.repo_link, R.drawable.ic_link) {
                        target = e.id
                        dialog = "repo_link"
                    })
                }
            } else if (banned) {
                if (owner == null) e.owner?.let { o -> add(Triple(R.string.community_author_page, R.drawable.ic_account_circle) { CommunityFeature.author(ctx, o) }) }
            } else {
                if (!mine) {
                    val on = e.id in liked
                    add(Triple(if (on) R.string.community_unlike else R.string.community_like, if (on) R.drawable.ic_favorite_fill else R.drawable.ic_favorite) { like(e, !on) })
                }
                val isKept = e.id in kept
                add(Triple(if (isKept) R.string.community_unfavorite else R.string.community_favorite, if (isKept) R.drawable.ic_bookmark_fill else R.drawable.ic_bookmark) { keep(e, !isKept) })
                // An icon pack of its own (not for one already made into one).
                if (local.none { it.id in packed }) add(Triple(R.string.install_as_pack, R.drawable.ic_grid_view) { getAsPack(src, e) })
                // (Not for one's own library: supporting oneself is no use.)
                if (!mine && e.support.isNotEmpty()) add(Triple(R.string.community_tip, R.drawable.ic_volunteer_activism) { supporting = e.id })
                // (Not on that uploader's own page.)
                if (owner == null) e.owner?.let { o -> add(Triple(R.string.community_author_page, R.drawable.ic_account_circle) { CommunityFeature.author(ctx, o) }) }
                if (!mine) add(Triple(R.string.community_report, R.drawable.ic_error) {
                    if (login == null) signInAsked() else {
                        target = e.id
                        dialog = "report"
                    }
                })
            }
            if (own || mine) add(Triple(R.string.delete, R.drawable.ic_delete) {
                target = e.id
                dialog = "delete"
            }) else if (login != null && me?.admin == true) {
                // Someone else's library, as this server's admin: hidden here (it can be taken back); taking it down, with
                // the reason its uploader is told and may appeal, is done on the server's admin page.
                add(Triple(R.string.admin_hide, R.drawable.ic_visibility_off) { adminHide(e) })
            }
        }
        val likes = counts[e.id] ?: e.likes
        val apps = usable[e.sha256]
        // How many of the apps here it has icons for (its likes, downloads or ratings when ranked by them).
        val figure = when {
            sort == "downloads" -> pluralStringResource(R.plurals.community_downloads, e.downloads.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(), e.downloads)
            sort == "rating" && !own -> ratingLine(e.ratingUp, e.ratingDown)
            own || sort == "likes" || apps == null -> pluralStringResource(R.plurals.community_likes, likes, likes)
            else -> pluralStringResource(R.plurals.covers_apps, apps, apps)
        }
        // Whose it is (names can be alike); one's own uploads: which version is up, to tell it from the one here.
        val end = if (own) e.version.ifEmpty { null }?.let { stringResource(R.string.version_value, it) } else e.who.takeIf { owner == null }
        SegmentedListItem(
            verticalAlignment = listItemAlignment(),
            onClick = { get(src, e) },
            enabled = downloading == null || busy,
            shapes = shapes,
            colors = segmentedColors(),
            leadingContent = {
                // Its cover, else four of its icons (as installed libraries' pictures).
                if (e.previews.isNotEmpty()) PreviewImage("community:${e.sha256}:$px:${e.previewKinds.joinToString()}:$own", Spacing.Space700) {
                    Community.picture(ctx, src, e, px, mine = own)
                } else Box(Modifier.size(Spacing.Space700), contentAlignment = Alignment.Center) { ListIcon(R.drawable.ic_collections) }
            },
            supportingContent = {
                // The rest (licence, size, version…) is on its preview page. Under it as labels: its ratings in Steam's
                // words (with enough of them), then its state here.
                Column(verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(Spacing.Space50)) {
                    Text(if (largeText()) detailed(figure, end).orEmpty() else figure)
                    val c = MaterialTheme.colorScheme
                    val labels = buildList {
                        if (!own && local.isNotEmpty()) add(if (upToDate) Triple(R.string.installed, c.secondaryContainer, c.onSecondaryContainer)
                            else Triple(R.string.community_update, c.primaryContainer, c.onPrimaryContainer))
                        // The library here is newer than the upload: "Edit and update" sends it.
                        if (own && local.any { (Versions.compare(it.version, e.version) ?: 0) > 0 }) add(Triple(R.string.mine_newer_here, c.primaryContainer, c.onPrimaryContainer))
                        // (The owner sees why others don't.)
                        if (own && e.hidden) add(Triple(if (e.id in takenDown) R.string.mod_taken_down else R.string.community_hidden, c.errorContainer, c.onErrorContainer))
                    }
                    val repo = e.repo.takeIf { own }
                    val rated = RatingLevel.of(e.ratingUp, e.ratingDown) != null
                    if (rated || labels.isNotEmpty() || (own && e.private) || repo != null) {
                        androidx.compose.foundation.layout.FlowRow(
                            horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(Spacing.Space50),
                            verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(Spacing.Space50),
                        ) {
                            RatingLabel(e.ratingUp, e.ratingDown)
                            if (own && e.private) StatusLabel(stringResource(R.string.mine_private_until, date(e.expires)), c.tertiaryContainer, c.onTertiaryContainer)
                            labels.forEach { (label, container, content) -> StatusLabel(stringResource(label), container, content) }
                            if (repo != null) {
                                StatusLabel(stringResource(R.string.repo_linked, repo.name), c.secondaryContainer, c.onSecondaryContainer)
                                // (Why the last try to take its release failed, for its owner.)
                                if (repo.error.isNotEmpty()) StatusLabel(communityError(resources, Community.ApiException(repo.error, 0)), c.errorContainer, c.onErrorContainer)
                            }
                        }
                    }
                }
            },
            trailingContent = trailing(end.takeUnless { largeText() }, if (own) TRAILING else TRAILING_NAME) {
                if (busy) {
                    val label = stringResource(R.string.downloading)
                    // (As wide as the button it stands in for, so the row's text stays put. Flat: m3 Progress indicators
                    // keeps the wave for sizes where it is seen.)
                    Box(Modifier.size(Spacing.Space600), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(
                            progress = { progress },
                            modifier = Modifier.size(Spacing.Space300).semantics {
                                contentDescription = label
                                liveRegion = LiveRegionMode.Polite
                            },
                        )
                    }
                } else {
                    // Expressive menu, as on the library page.
                    Box {
                        var menu by remember { mutableStateOf(false) }
                        TooltipIconButton(R.drawable.ic_more_vert, stringResource(R.string.more_choices), enabled = downloading == null) { menu = true }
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
            },
        ) { Text(e.title(locale)) }
    }
    // What each library is searched by (folded once per catalog): its names and descriptions in every language, author,
    // uploader and licence. Searching happens here, on the catalog already downloaded: what is typed never leaves the
    // device, and is compared as plain text only (Search).
    val haystacks = remember(catalog) {
        catalog?.getOrNull()?.entries.orEmpty().associate { e ->
            e.id to Search.haystack(listOf(e.name, e.description, e.author, e.owner?.let { "@$it" }, e.license) +
                e.translations.values.flatMap { listOf(it.name, it.description) })
        }
    }
    // The catalog's tab: what the source says first, then the ranking and the libraries, and whose they are.
    fun LazyListScope.librariesTab(source: String) {
        val notice = catalog?.getOrNull()?.notice
        if (notice != null) item(contentType = "notice", key = "notice") {
            androidx.compose.material3.Surface(
                color = MaterialTheme.colorScheme.secondaryContainer, contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth().padding(top = Spacing.Space100),
            ) {
                androidx.compose.foundation.layout.Row(Modifier.padding(Spacing.Space200), horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(Spacing.Space150)) {
                    IconRes(R.drawable.ic_info)
                    Text(notice, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        val r = catalog
        if (r == null) {
            item(contentType = "loading") {
                val loading = stringResource(R.string.loading)
                Box(Modifier.fillMaxWidth().padding(top = Spacing.Space700), contentAlignment = Alignment.Center) {
                    LoadingIndicator(Modifier.semantics { contentDescription = loading })
                }
            }
            return
        }
        val c = r.getOrNull()
        if (c == null) {
            val why = r.exceptionOrNull()
            item(contentType = "empty") {
                EmptyState(why?.let { communityError(LocalResources.current, it) } ?: stringResource(R.string.community_unavailable), R.drawable.ic_error, error = true) {
                    FilledTonalButton(shapes = ButtonDefaults.shapes(), onClick = { reload++ }) { Text(stringResource(R.string.retry)) }
                }
            }
            return
        }
        // Said first, so it is read before the list it qualifies.
        // (Reached but refused: what the server says, not that there is no connection.)
        val refused = c.refused
        if (refused != null) item(contentType = "notice", key = "notice:refused") {
            Text(communityError(LocalResources.current, refused), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(top = Spacing.Space200).padding(horizontal = Spacing.Space200))
        }
        listOfNotNull(R.string.community_offline.takeIf { c.stale && refused == null }, R.string.community_newer.takeIf { c.newer }).forEach { n ->
            item(contentType = "notice", key = "notice:$n") {
                Text(stringResource(n), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = Spacing.Space200).padding(horizontal = Spacing.Space200))
            }
        }
        if (c.entries.isEmpty()) {
            item(contentType = "empty") { EmptyState(stringResource(R.string.community_empty), R.drawable.ic_collections) }
            return
        }
        // The wishing well; a wish that came true since the user last looked is said there, once.
        if (c.entries.any { it.wishes != null } && !(banned && me?.wishes == null)) {
            val news = me?.wishes
            if (news != null && news.granted > 0) item(contentType = "notice", key = "wish_granted") { WishGranted(news) { WishesActivity.open(ctx) } }
            else group(null, 1, id = "wishes") { _, shapes -> NavItem(R.drawable.ic_wand_stars, stringResource(R.string.wishes), wishNews(news), shapes) { WishesActivity.open(ctx) } }
        }
        // How they are ordered; the kept ones alone (once there are some), those of the authors followed (once there are
        // some). The chips wrap rather than scroll, so none is cut off at the margin.
        item(contentType = "chips", key = "sort") {
            androidx.compose.foundation.layout.FlowRow(
                horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(Spacing.Space100),
                modifier = Modifier.padding(top = Spacing.Space100),
            ) {
                val options = listOfNotNull("new" to R.string.community_sort_new, ("here" to R.string.community_sort_here).takeIf { usable.isNotEmpty() || sort == "here" },
                    "likes" to R.string.community_sort_likes, "downloads" to R.string.community_sort_downloads, "rating" to R.string.community_sort_rating,
                    "name" to R.string.community_sort_name)
                SortChip(options, sort) { sort = it }
                if (kept.isNotEmpty() || keptOnly) {
                    FilterChip(shapes = FilterChipDefaults.shapes(), selected = keptOnly, onClick = { keptOnly = !keptOnly },
                        label = { ChipLabel(stringResource(R.string.community_kept)) }, leadingIcon = filterCheck(keptOnly))
                }
                if (me?.following.orEmpty().isNotEmpty() || followingOnly) {
                    FilterChip(shapes = FilterChipDefaults.shapes(), selected = followingOnly, onClick = { followingOnly = !followingOnly },
                        label = { ChipLabel(stringResource(R.string.community_following)) }, leadingIcon = filterCheck(followingOnly))
                }
            }
        }
        val followed = me?.following.orEmpty()
        val entries = sorted(c.entries.filter { (!keptOnly || it.id in kept) && (!followingOnly || it.owner?.lowercase() in followed) })
        // (None kept any more, or none of the authors followed has one now.)
        if (entries.isEmpty()) item(contentType = "empty", key = "none") { EmptyState(stringResource(R.string.no_matching_libraries), R.drawable.ic_collections) }
        group(null, entries.size, key = { entries[it].id }, id = "catalog") { i, shapes -> LibraryRow(source, entries[i], shapes) }
        item(contentType = "footer") {
            Text(stringResource(R.string.community_notice), style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = Spacing.Space300, bottom = Spacing.Space100).padding(horizontal = Spacing.Space200))
        }
    }

    // The authors' tab: ranked by the server, each opens their page.
    fun LazyListScope.authorsTab(source: String) {
        authorSorts(authorSort) { authorSort = it }
        val r = authors
        val failure = r?.exceptionOrNull()
        when {
            r == null -> item(contentType = "loading") {
                val loading = stringResource(R.string.loading)
                Box(Modifier.fillMaxWidth().padding(top = Spacing.Space700), contentAlignment = Alignment.Center) {
                    LoadingIndicator(Modifier.semantics { contentDescription = loading })
                }
            }
            failure != null -> item(contentType = "empty") {
                EmptyState(communityError(LocalResources.current, failure), R.drawable.ic_error, error = true) {
                    FilledTonalButton(shapes = ButtonDefaults.shapes(), onClick = { reload++ }) { Text(stringResource(R.string.retry)) }
                }
            }
            r.getOrThrow().isEmpty() -> item(contentType = "empty") { EmptyState(stringResource(R.string.no_matching_authors), R.drawable.ic_group) }
            else -> {
                val all = r.getOrThrow()
                group(null, all.size, key = { all[it].login }, id = "authors") { i, shapes -> AuthorRow(all[i], authorSort, source, shapes) }
            }
        }
    }

    // The account's tab. Signed out: signing in, then where the libraries come from and its policies. Signed in: who
    // they are shown as, what they can do with their account (docs/PRIVACY.md §10), their uploads and decisions about
    // them, the source and its policies; signing out and deleting the account apart, last.
    fun LazyListScope.meTab(source: String) {
        val account = me
        if (login == null) {
            group(null, 1, id = "sign_in") { _, shapes ->
                SegmentedListItem(
                    verticalAlignment = listItemAlignment(),
                    onClick = { signInAsked() },
                    enabled = !signIn.busy,
                    shapes = shapes,
                    colors = segmentedColors(),
                    leadingContent = { ListIcon(R.drawable.ic_account_circle) },
                    supportingContent = {
                        Text(stringResource(if (signIn.waiting) R.string.community_signing_in else R.string.community_sign_in))
                    },
                    trailingContent = { if (signIn.waiting) LoadingIndicator(Modifier.size(Spacing.Space300)) },
                ) { Text(stringResource(R.string.community_account)) }
            }
        } else {
            if (account == null) item(contentType = "loading", key = "me_state") { PageState(meFailed) { reload++ } }
            // Their picture and name in a group of their own (a picture is wider than an icon: the other rows' text would
            // not line up with it).
            if (account != null && !account.banned) group(null, 1, id = "me_name") { _, shapes ->
                SegmentedListItem(
                    verticalAlignment = listItemAlignment(),
                    onClick = { dialog = "name" },
                    shapes = shapes,
                    colors = segmentedColors(),
                    leadingContent = { CommunityAvatar(account.name.ifEmpty { "@$login" }, account.avatar.chosen, LIST_AVATAR, source = source) },
                    supportingContent = {
                        Text(lines(account.name.ifEmpty { null } ?: "@$login", if (account.nameHidden) stringResource(R.string.community_hidden) else null))
                    },
                ) { Text(stringResource(R.string.community_name)) }
            }
            // The site owner asked them to be an administrator: their answer is asked here, until given.
            if (account != null && account.adminInvite > 0 && !account.banned) group(null, 1, id = "admin_invite") { _, shapes ->
                SegmentedListItem(
                    verticalAlignment = listItemAlignment(),
                    shapes = shapes,
                    colors = segmentedColors(),
                    leadingContent = { ListIcon(R.drawable.ic_shield_person) },
                    supportingContent = {
                        Column {
                            androidx.compose.foundation.layout.Spacer(Modifier.size(Spacing.Space100))
                            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = ButtonGroupDefaults.HorizontalArrangement) {
                                FilledTonalButton(shapes = ButtonDefaults.shapes(), onClick = { dialog = "admin_accept" }) { Text(stringResource(R.string.admin_invite_accept)) }
                                TextButton(shapes = ButtonDefaults.shapes(), onClick = { answerInvite("decline") }) { Text(stringResource(R.string.admin_invite_decline)) }
                            }
                        }
                    },
                ) { Text(stringResource(R.string.admin_invite_title)) }
            }
            val rows = buildList {
                if (account != null && account.deleteAt > 0) add("deleting")
                if (account != null) {
                    if (!account.banned) {
                        // (Their page is there while one of their libraries is in the catalog.)
                        if (account.libraries.any { !it.private && !it.hidden }) add("page")
                        add("profile"); add("support"); add("repo")
                    }
                    // Reviews of their libraries and their figures (once they uploaded one), the reviews they wrote (banned
                    // too: they may delete them), this server's administrators (for its owner and administrators).
                    if (account.libraries.isNotEmpty()) {
                        add("received")
                        add("stats")
                    }
                    add("written")
                    if (account.wishes != null) add("wishes")
                    if (account.feedback != null) add("feedback")
                    if (account.role != null && !account.banned) add("admins")
                    add("export")
                }
            }
            group(null, rows.size, key = { rows[it] }, id = "me") { i, shapes ->
                when (rows[i]) {
                    "deleting" -> if (account != null) {
                        val button = @Composable {
                            FilledTonalButton(shapes = ButtonDefaults.shapes(), onClick = ::restoreAccount) { Text(stringResource(R.string.undo)) }
                        }
                        val under = buttonUnder(stringResource(R.string.undo), stringResource(R.string.community_deleting, date(account.deleteAt)))
                        SegmentedListItem(
                            verticalAlignment = listItemAlignment(),
                            shapes = shapes,
                            colors = segmentedColors(),
                            leadingContent = { ListIcon(R.drawable.ic_error) },
                            supportingContent = textAndButton(null, button.takeIf { under }),
                            trailingContent = button.takeIf { !under },
                        ) {
                            Text(stringResource(R.string.community_deleting, date(account.deleteAt)), color = MaterialTheme.colorScheme.error)
                        }
                    }
                    "profile" -> NavItem(R.drawable.ic_edit, stringResource(R.string.community_profile),
                        account?.bio?.lineSequence()?.firstOrNull()?.ifEmpty { null }
                            ?: listPhrase(account?.contacts.orEmpty().map { it.shown }).ifEmpty { stringResource(R.string.not_set) }, shapes) {
                        ctx.startActivity(android.content.Intent(ctx, CommunityProfileActivity::class.java))
                    }
                    "page" -> NavItem(R.drawable.ic_account_circle, stringResource(R.string.community_author_page), "@$login", shapes) {
                        CommunityFeature.author(ctx, login)
                    }
                    "repo" -> NavItem(R.drawable.ic_code, stringResource(R.string.repo_publish), null, shapes) { dialog = "repo_publish" }
                    "received" -> {
                        val n = account?.newReviews ?: 0
                        NavItem(R.drawable.ic_reviews, stringResource(R.string.me_reviews_received),
                            if (n > 0) pluralStringResource(R.plurals.me_reviews_new, n, n) else null, shapes) { ReviewListActivity.open(ctx, received = true) }
                    }
                    "written" -> {
                        val n = account?.newReplies ?: 0
                        NavItem(R.drawable.ic_rate_review, stringResource(R.string.me_reviews_written),
                            if (n > 0) pluralStringResource(R.plurals.me_replies_new, n, n) else null, shapes) { ReviewListActivity.open(ctx, received = false) }
                    }
                    "wishes" -> NavItem(R.drawable.ic_wand_stars, stringResource(R.string.wishes), wishNews(account?.wishes), shapes) { WishesActivity.open(ctx) }
                    "feedback" -> NavItem(R.drawable.ic_feedback, stringResource(R.string.feedback), feedbackNews(account?.feedback), shapes) { FeedbackActivity.open(ctx) }
                    "stats" -> NavItem(R.drawable.ic_insights, stringResource(R.string.me_stats), null, shapes) { CreatorStatsActivity.open(ctx) }
                    "admins" -> NavItem(R.drawable.ic_manage_accounts, stringResource(R.string.me_admins),
                        stringResource(if (account?.role == "owner") R.string.role_owner else R.string.role_admin), shapes) { CommunityAdminsActivity.open(ctx) }
                    "support" -> NavItem(R.drawable.ic_volunteer_activism, stringResource(R.string.community_support),
                        listPhrase(account?.support.orEmpty().map { supportName(it) }).ifEmpty { stringResource(R.string.not_set) }, shapes) {
                        ctx.startActivity(android.content.Intent(ctx, CommunitySupportActivity::class.java))
                    }
                    else -> NavItem(R.drawable.ic_download, stringResource(R.string.community_export), null, shapes) {
                        openOrToast(ctx) { exportJson.launch("hometint-community-$login.json") }
                    }
                }
            }
            // Their uploads (hidden ones too: the owner sees why), under the decisions about them.
            val decisions = account?.decisions.orEmpty().sortedByDescending { it.at }
            val mine = account?.libraries.orEmpty()
            group(mineHeader, decisions.size, key = { "decision:" + decisions[it].id }, id = "decisions") { i, shapes ->
                val d = decisions[i]
                SegmentedListItem(
                    verticalAlignment = listItemAlignment(),
                    onClick = {
                        decisionId = d.id
                        dialog = "decision"
                    },
                    shapes = shapes,
                    colors = segmentedColors(),
                    leadingContent = {
                        ListIcon(R.drawable.ic_error,
                            tint = if (d.standing) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                    },
                    supportingContent = { Text(decisionStatus(d)) },
                ) { Text(decisionTitle(d)) }
            }
            group(if (decisions.isNotEmpty()) null else mineHeader, mine.size, key = { mine[it].id }, id = "mine") { i, shapes ->
                LibraryRow(source, mine[i], shapes, own = true)
            }
        }
        val about = listOf("source", "privacy", "rules")
        group(null, about.size, key = { about[it] }, id = "about") { i, shapes ->
            when (about[i]) {
                "source" -> {
                    SegmentedListItem(
                        verticalAlignment = listItemAlignment(),
                        onClick = { dialog = if (sources.isEmpty()) "add" else "sources" },
                        shapes = shapes,
                        colors = segmentedColors(),
                        leadingContent = { ListIcon(R.drawable.ic_language) },
                        supportingContent = { Text(source.removePrefix("https://").removeSuffix("/")) },
                    ) { Text(stringResource(R.string.community_source)) }
                }
                "privacy" -> NavItem(R.drawable.ic_gavel, stringResource(R.string.community_privacy), null, shapes) { open(privacy) }
                else -> NavItem(R.drawable.ic_rule, stringResource(R.string.community_rules), null, shapes) { open("${source}rules") }
            }
        }
        if (login != null) {
            val leave = buildList {
                add("sign_out")
                if (account != null && account.deleteAt == 0L) add("delete")
            }
            group(null, leave.size, key = { leave[it] }, id = "leave") { i, shapes ->
                if (leave[i] == "sign_out") {
                    NavItem(R.drawable.ic_logout, stringResource(R.string.community_sign_out), stringResource(R.string.community_signed_in_as, login), shapes) {
                        signOut.start()
                    }
                } else {
                    // (In the error colour: it can't be taken back once its days are over.)
                    SegmentedListItem(
                        verticalAlignment = listItemAlignment(),
                        onClick = { dialog = "delete_account" },
                        shapes = shapes,
                        colors = segmentedColors(),
                        leadingContent = { ListIcon(R.drawable.ic_person_remove, tint = MaterialTheme.colorScheme.error) },
                    ) { Text(stringResource(R.string.community_delete_account), color = MaterialTheme.colorScheme.error) }
                }
            }
        }
    }

    if (owner != null) {
        // One author: their counts and what they say about themselves, following them, how to reach and support them,
        // their libraries.
        val self = owner.equals(login, ignoreCase = true)
        // (One's own page is read again on coming back: its bio and contacts may have been changed meanwhile. The last
        // answer stays shown while it is asked again.)
        val page by produceState<Result<Community.AuthorPage>?>(null, reload, source, login, resumed.takeIf { self }) {
            // (Tried again: loading, not the failure from before.)
            if (value?.isFailure == true) value = null
            val r = source?.let { s -> withContext(Dispatchers.IO) { runCatching { Community.author(ctx, s, owner) } } }
            value = if (r?.isFailure == true && value?.isSuccess == true) value else r
        }
        val p = page?.getOrNull()
        LaunchedEffect(p) {
            authorEntries = p?.entries.orEmpty()
            authorHasPicture = p?.author?.avatar != null
            authorSupport = p?.support.orEmpty()
        }
        // As the user sets it (shown at once; the server's count follows).
        var following by remember(p) { mutableStateOf(p?.following == true) }
        var followers by remember(p) { mutableIntStateOf(p?.author?.followers ?: 0) }
        fun follow(on: Boolean) {
            val s = source ?: return
            if (login == null) return signInAsked()
            following = on
            followers = (followers + if (on) 1 else -1).coerceAtLeast(0)
            scope.launch {
                withContext(Dispatchers.IO) { runCatching { Community.follow(ctx, s, owner, on) } }
                    .onSuccess { followers = it }
                    .onFailure {
                        following = !on
                        followers = p?.author?.followers ?: 0
                        failed(it)
                    }
            }
        }
        val theirs = sorted(p?.entries.orEmpty())
        Page(title = p?.author?.who ?: "@$owner", onBack = nav.back, snackbar = snackbar) {
            val r = page
            val s = source
            when {
                r == null -> item(contentType = "loading") {
                    val loading = stringResource(R.string.loading)
                    Box(Modifier.fillMaxWidth().padding(top = Spacing.Space700), contentAlignment = Alignment.Center) {
                        LoadingIndicator(Modifier.semantics { contentDescription = loading })
                    }
                }
                p == null || s == null -> item(contentType = "empty") {
                    val why = r.exceptionOrNull()?.takeUnless { it is Community.ApiException && it.code == "not_found" }
                    if (why == null) EmptyState(stringResource(R.string.no_matching_libraries), R.drawable.ic_collections)
                    else EmptyState(communityError(LocalResources.current, why), R.drawable.ic_error, error = true) {
                        FilledTonalButton(shapes = ButtonDefaults.shapes(), onClick = { reload++ }) { Text(stringResource(R.string.retry)) }
                    }
                }
                else -> {
                    val a = p.author
                    item(contentType = "author", key = "author") {
                        Column(Modifier.fillMaxWidth().padding(horizontal = Spacing.Space200, vertical = Spacing.Space100),
                            verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(Spacing.Space150)) {
                            val figures = listOf(
                                a.libraries.toLong() to R.string.stat_libraries,
                                a.likes.toLong() to R.string.stat_likes,
                                a.downloads to R.string.stat_downloads,
                                followers.toLong() to R.string.stat_followers,
                            )
                            // (Beside the picture while their words fit there whole.)
                            androidx.compose.foundation.layout.BoxWithConstraints {
                                val beside = figuresFit(figures, maxWidth - Spacing.Space700 - Spacing.Space200)
                                if (beside) androidx.compose.foundation.layout.Row(verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(Spacing.Space200)) {
                                    CommunityAvatar(a.who, a.avatar, Spacing.Space700, MaterialTheme.typography.titleLarge, source = s)
                                    Figures(figures, Modifier.weight(1f))
                                } else Column(verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(Spacing.Space150)) {
                                    CommunityAvatar(a.who, a.avatar, Spacing.Space700, MaterialTheme.typography.titleLarge, source = s)
                                    Figures(figures, Modifier.fillMaxWidth())
                                }
                            }
                            RoleLabel(a.role)
                            if (p.bio.isNotEmpty()) Text(p.bio, style = MaterialTheme.typography.bodyLarge)
                            // One's own page: changing what it shows. Someone else's (a GitHub account): following them (a
                            // filled button until followed, then a tonal one).
                            if (self) {
                                FilledTonalButton(shapes = ButtonDefaults.shapes(), enabled = !banned,
                                    onClick = { ctx.startActivity(android.content.Intent(ctx, CommunityProfileActivity::class.java)) }) {
                                    Icon(painterResource(R.drawable.ic_edit), contentDescription = null, modifier = Modifier.size(ButtonDefaults.iconSizeFor(ButtonDefaults.MinHeight)))
                                    androidx.compose.foundation.layout.Spacer(Modifier.size(ButtonDefaults.IconSpacing))
                                    Text(stringResource(R.string.community_edit_profile))
                                }
                            } else if (a.github && !banned) {
                                val label: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit = {
                                    Icon(painterResource(if (following) R.drawable.ic_check else R.drawable.ic_person_add), contentDescription = null,
                                        modifier = Modifier.size(ButtonDefaults.iconSizeFor(ButtonDefaults.MinHeight)))
                                    androidx.compose.foundation.layout.Spacer(Modifier.size(ButtonDefaults.IconSpacing))
                                    Text(stringResource(if (following) R.string.community_following else R.string.community_follow))
                                }
                                if (following) FilledTonalButton(shapes = ButtonDefaults.shapes(), onClick = { follow(false) }, content = label)
                                else androidx.compose.material3.Button(shapes = ButtonDefaults.shapes(), onClick = { follow(true) }, content = label)
                            }
                        }
                    }
                    val rows = buildList {
                        if (a.github) add("github")
                        p.contacts.indices.forEach { add("contact:$it") }
                        if (p.support.isNotEmpty() && !self) add("support")
                        if (p.reportable && !self && !banned) add("report")
                    }
                    group(null, rows.size, key = { rows[it] }, id = "author") { i, shapes ->
                        val row = rows[i]
                        when {
                            row == "github" -> NavItem(R.drawable.ic_link, "GitHub", "@$owner", shapes) { open("https://github.com/$owner") }
                            row == "report" -> NavItem(R.drawable.ic_error, stringResource(R.string.community_report_profile), null, shapes) {
                                if (login == null) signInAsked() else dialog = "report_name"
                            }
                            row == "support" -> NavItem(R.drawable.ic_volunteer_activism, stringResource(R.string.community_tip), listPhrase(p.support.map { supportName(it) }), shapes) {
                                supportingAuthor = true
                            }
                            else -> ContactItem(p.contacts[row.removePrefix("contact:").toInt()], shapes) { message(it) }
                        }
                    }
                    group(catalogHeader, theirs.size, key = { theirs[it].id }, id = "theirs") { i, shapes -> LibraryRow(s, theirs[i], shapes) }
                }
            }
        }
    } else SearchPage(
        title = stringResource(R.string.community),
        hint = stringResource(if (tab == TAB_AUTHORS) R.string.community_authors_search else R.string.community_search),
        onBack = nav.back,
        snackbar = snackbar,
        results = { terms, _ ->
            val s = source
            // (Not read yet, or couldn't be: said, rather than that nothing matches.)
            val read = if (tab == TAB_AUTHORS) authors else catalog
            if (s != null && read?.getOrNull() == null) PageState(read?.exceptionOrNull()) { reload++ }
            else if (s != null && tab == TAB_AUTHORS) {
                val found = authors?.getOrNull().orEmpty().filter { Search.matches(terms, authorHaystacks[it.login].orEmpty()) }
                if (found.isEmpty()) NoResults(stringResource(R.string.no_matching_authors))
                else LazyColumn(contentPadding = PaddingValues(horizontal = windowMargin(), vertical = Spacing.Space100)) {
                    group(null, found.size, key = { found[it].login }, id = "found") { i, shapes -> AuthorRow(found[i], authorSort, s, shapes) }
                }
            } else {
                val c = catalog?.getOrNull()
                if (c != null && s != null) {
                    // Libraries whose name holds the words first, then the others, each in the catalog's order.
                    val found = sorted(c.entries.filter { Search.matches(terms, haystacks[it.id].orEmpty()) })
                        .sortedBy { if (Search.matches(terms, Search.haystack(listOf(it.title(locale), it.name)))) 0 else 1 }
                    if (found.isEmpty()) NoResults(stringResource(R.string.no_matching_libraries))
                    else LazyColumn(contentPadding = PaddingValues(horizontal = windowMargin(), vertical = Spacing.Space100)) {
                        group(null, found.size, key = { found[it].id }, id = "found") { i, shapes -> LibraryRow(s, found[i], shapes) }
                    }
                }
            }
        },
        // Primary tabs (m3 Tabs): on the page colour like the search bar above them; an inactive tab's label in
        // on-surface-variant, as the spec's colour roles say (Tab's default would keep the active tab's primary).
        // (No tabs until there is a source: there is nothing to show in them.)
        tabs = if (source == null) null else {
            {
                PrimaryTabRow(selectedTabIndex = tab, containerColor = pageColor()) {
                    listOf(R.string.tab_libraries, R.string.community_authors, R.string.community_tab_me).forEachIndexed { i, label ->
                        Tab(selected = tab == i, onClick = { tab = i }, unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            text = { Text(stringResource(label), maxLines = 1, overflow = TextOverflow.Ellipsis) })
                    }
                }
            }
        },
        listKey = tab.takeIf { source != null },
    ) {
        if (source == null) {
            item(contentType = "empty") {
                EmptyState(stringResource(R.string.community_no_source), R.drawable.ic_language) {
                    FilledTonalButton(shapes = ButtonDefaults.shapes(), onClick = { dialog = "add" }) {
                        Text(stringResource(R.string.community_add_source))
                    }
                }
            }
            return@SearchPage
        }
        when (tab) {
            TAB_AUTHORS -> authorsTab(source)
            TAB_ME -> meTab(source)
            else -> librariesTab(source)
        }
    }

    val entryName = (catalog?.getOrNull()?.entries.orEmpty() + me?.libraries.orEmpty() + authorEntries).firstOrNull { it.id == target }?.title(locale).orEmpty()
    val supported = (authorEntries + catalog?.getOrNull()?.entries.orEmpty() + me?.libraries.orEmpty()).firstOrNull { it.id == supporting }
    val supportSource = source
    if (supported != null && supportSource != null && supported.support.isNotEmpty()) {
        SupportEntriesSheet(
            title = stringResource(R.string.community_tip),
            entries = supported.support,
            image = { id -> withContext(Dispatchers.IO) { Community.code(ctx, supportSource, id) } },
            onDismiss = { supporting = null },
            message = { message(it) },
        )
    } else if (supportingAuthor && owner != null && supportSource != null && authorSupport.isNotEmpty()) {
        SupportEntriesSheet(
            title = stringResource(R.string.community_tip),
            entries = authorSupport,
            image = { id -> withContext(Dispatchers.IO) { Community.code(ctx, supportSource, id) } },
            onDismiss = { supportingAuthor = false },
            message = { message(it) },
        )
    }
    if (policiesDue && dialog == null) source.let { s ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = {},
            properties = androidx.compose.ui.window.DialogProperties(dismissOnClickOutside = false, dismissOnBackPress = false),
            title = { Text(stringResource(R.string.community_policies_updated)) },
            text = { PolicyLinks(s, R.string.community_policies_updated_body) },
            confirmButton = {
                TextButton(shapes = ButtonDefaults.shapes(), onClick = {
                    Community.consent(ctx, s, policies)
                    policiesAsked = true
                }) { Text(stringResource(R.string.community_policies_agree)) }
            },
            dismissButton = {
                // (The button says it signs out: done at once, not asked again, so the user can't stay signed in
                // without having agreed.)
                TextButton(shapes = ButtonDefaults.shapes(), onClick = {
                    policiesAsked = true
                    signOut.now()
                }) { Text(stringResource(R.string.community_policies_decline)) }
            },
        )
    }
    when (dialog) {
        "sources" -> SourceDialog(
            sources = sources, selected = source, builtIn = Community.normalize(BuildConfig.COMMUNITY_SERVER),
            onDismiss = { dialog = null }, onAdd = { dialog = "add" },
            onRemove = { s ->
                Community.removeSource(ctx, s)
                reload++
            },
        ) { s ->
            Community.setCurrent(ctx, s)
            dialog = null
            reload++
        }
        "add" -> TextInputDialog(
            title = stringResource(R.string.community_add_source), initial = "https://", confirm = stringResource(R.string.community_add_source),
            invalid = stringResource(R.string.community_source_invalid), url = true, check = { Community.normalize(it) },
            onDismiss = { dialog = null },
        ) { address ->
            if (address != Community.normalize(BuildConfig.COMMUNITY_SERVER)) {
                pendingSource = address
                dialog = "third_party"
            } else {
                Community.addSource(ctx, address)?.let { Community.setCurrent(ctx, it) }
                dialog = null
                reload++
            }
        }
        "third_party" -> AlertDialog(
            onDismissRequest = { dialog = null },
            icon = { Icon(painterResource(R.drawable.ic_language), contentDescription = null) },
            title = { Text(stringResource(R.string.community_third_party_title)) },
            text = { Text(stringResource(R.string.community_third_party_body)) },
            confirmButton = {
                TextButton(shapes = ButtonDefaults.shapes(), onClick = {
                    pendingSource?.let { a -> Community.addSource(ctx, a)?.let { Community.setCurrent(ctx, it) } }
                    pendingSource = null
                    dialog = null
                    reload++
                }) { Text(stringResource(R.string.community_add_source)) }
            },
            dismissButton = { TextButton(shapes = ButtonDefaults.shapes(), onClick = { dialog = null }) { Text(stringResource(android.R.string.cancel)) } },
        )
        // (One of the user's own public repositories, chosen, then authorized: the server reads its releases from then on.)
        "repo_publish", "repo_link" -> source?.let { src -> RepoPickerDialog(
            source = src, title = stringResource(if (dialog == "repo_link") R.string.repo_link else R.string.repo_publish), onDismiss = { dialog = null },
        ) { repo ->
            val linking = dialog == "repo_link"
            dialog = null
            val s = src
            val id = target
            scope.launch {
                withContext(Dispatchers.IO) {
                    runCatching { if (linking && id != null) Community.linkRepo(ctx, s, id, repo) else Community.publishRepo(ctx, s, repo, private = false) }
                }.onSuccess { e ->
                    message(resources.getString(if (linking) R.string.repo_updated else R.string.uploaded, e.title(locale)))
                    reload++
                }.onFailure(::failed)
            }
        } }
        "name" -> TextInputDialog(
            title = stringResource(R.string.community_name), initial = me?.name.orEmpty(), confirm = stringResource(R.string.save),
            // (Emptied: the GitHub user name is shown.)
            check = { moe.shiomi.hometint.format.Safe.text(it, Community.NAME_MAX) }, onDismiss = { dialog = null },
        ) { name ->
            dialog = null
            val s = source ?: return@TextInputDialog
            scope.launch {
                withContext(Dispatchers.IO) { runCatching { Community.setName(ctx, s, name) } }.onSuccess { reload++ }.onFailure(::failed)
            }
        }
        "decision" -> me?.decisions?.firstOrNull { it.id == decisionId }?.let { d ->
            AlertDialog(
                onDismissRequest = { dialog = null },
                icon = { Icon(painterResource(R.drawable.ic_error), contentDescription = null) },
                title = { Text(decisionTitle(d)) },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(Spacing.Space100)) {
                        // (What happened and against what; which part of the policy is not said, nor how it was found.)
                        Text(stringResource(R.string.mod_policy_violation))
                        Text(date(d.at), style = MaterialTheme.typography.bodySmall)
                        val label = MaterialTheme.typography.labelLarge
                        if (d.note.isNotEmpty()) {
                            Text(stringResource(R.string.mod_note), style = label, modifier = Modifier.padding(top = Spacing.Space100))
                            Text(d.note)
                        }
                        if (d.appeal.isNotEmpty()) {
                            Text(stringResource(R.string.mod_your_appeal), style = label, modifier = Modifier.padding(top = Spacing.Space100))
                            Text(d.appeal)
                        }
                        if (d.answer.isNotEmpty()) {
                            Text(stringResource(R.string.mod_answer), style = label, modifier = Modifier.padding(top = Spacing.Space100))
                            Text(d.answer)
                        }
                        Text(decisionStatus(d), style = label, modifier = Modifier.padding(top = Spacing.Space100))
                        if (me?.warned == true && d.kind == "library" && d.standing) Text(stringResource(R.string.mod_warning))
                        val link = androidx.compose.ui.text.TextLinkStyles(androidx.compose.ui.text.SpanStyle(
                            color = MaterialTheme.colorScheme.primary, textDecoration = androidx.compose.ui.text.style.TextDecoration.Underline))
                        val rules = stringResource(R.string.community_rules)
                        Text(androidx.compose.ui.text.buildAnnotatedString {
                            withLink(androidx.compose.ui.text.LinkAnnotation.Clickable("rules", link) { open(source?.let { "${it}rules" }) }) { append(rules) }
                        }, modifier = Modifier.padding(top = Spacing.Space100))
                    }
                },
                confirmButton = {
                    if (d.canAppeal) TextButton(shapes = ButtonDefaults.shapes(), onClick = { dialog = "appeal" }) { Text(stringResource(R.string.mod_appeal)) }
                    else TextButton(shapes = ButtonDefaults.shapes(), onClick = { dialog = null }) { Text(stringResource(android.R.string.ok)) }
                },
                dismissButton = if (d.canAppeal) ({ TextButton(shapes = ButtonDefaults.shapes(), onClick = { dialog = null }) { Text(stringResource(R.string.close)) } }) else null,
            )
        }
        "appeal" -> TextInputDialog(
            title = stringResource(R.string.mod_appeal), initial = drafts[decisionId].orEmpty(), confirm = stringResource(R.string.mod_appeal), multiline = true,
            message = stringResource(R.string.mod_appeal_hint), sticky = true,
            onChange = { text -> decisionId?.let { id -> if (drafts[id] != text) drafts = HashMap(drafts).apply { put(id, text) } } },
            check = { moe.shiomi.hometint.format.Safe.text(it, Community.APPEAL_MAX, multiline = true).trim().ifEmpty { null } },
            onDismiss = { dialog = null },
        ) { text ->
            dialog = null
            val s = source ?: return@TextInputDialog
            val id = decisionId ?: return@TextInputDialog
            scope.launch {
                withContext(Dispatchers.IO) { runCatching { Community.appeal(ctx, s, id, text) } }
                    .onSuccess {
                        drafts = HashMap(drafts).apply { remove(id) }
                        message(resources.getString(R.string.mod_appeal_sent))
                        reload++
                    }.onFailure { e ->
                        failed(e)
                        // (Not sent, and it may still be: back to the text. Refused for good: the page says why.)
                        if (e !is Community.ApiException || e.code !in setOf("already_appealed", "appeal_closed", "not_found")) dialog = "appeal"
                    }
            }
        }
        "admin_accept" -> AlertDialog(
            onDismissRequest = { dialog = null },
            icon = { Icon(painterResource(R.drawable.ic_shield_person), contentDescription = null) },
            title = { Text(stringResource(R.string.admin_invite_title)) },
            text = { Text(stringResource(R.string.admin_accept_body)) },
            confirmButton = {
                TextButton(shapes = ButtonDefaults.shapes(), onClick = {
                    dialog = null
                    answerInvite("accept")
                }) { Text(stringResource(R.string.admin_invite_accept)) }
            },
            dismissButton = { TextButton(shapes = ButtonDefaults.shapes(), onClick = { dialog = null }) { Text(stringResource(android.R.string.cancel)) } },
        )
        "delete_account" -> AlertDialog(
            onDismissRequest = { dialog = null },
            icon = { Icon(painterResource(R.drawable.ic_person_remove), contentDescription = null) },
            title = { Text(stringResource(R.string.community_delete_account_title)) },
            text = {
                val days = me?.deleteDays ?: 14
                Text(pluralStringResource(R.plurals.community_delete_account_body, days, days))
            },
            confirmButton = {
                TextButton(shapes = ButtonDefaults.shapes(), onClick = {
                    dialog = null
                    deleteAccount()
                }) { Text(stringResource(R.string.community_delete_account)) }
            },
            dismissButton = { TextButton(shapes = ButtonDefaults.shapes(), onClick = { dialog = null }) { Text(stringResource(android.R.string.cancel)) } },
        )
        // (Their picture can be reported while they show one.)
        "report_name" -> ReportDialog(
            title = stringResource(R.string.community_report_profile),
            reasons = PROFILE_REPORT_REASONS.filter { it.first != "avatar" || authorHasPicture },
            draft = reportDraft,
            onDismiss = {
                dialog = null
                reportDraft = null
            },
        ) { reason, note ->
            dialog = null
            reportDraft = null
            val s = source ?: return@ReportDialog
            val who = owner ?: return@ReportDialog
            scope.launch {
                withContext(Dispatchers.IO) { runCatching { Community.reportUser(ctx, s, who, reason, note) } }
                    .onSuccess { message(resources.getString(R.string.community_reported)) }.onFailure {
                        failed(it)
                        if (mayStillWork(it) && dialog == null) {
                            reportDraft = reason to note
                            dialog = "report_name"
                        }
                    }
            }
        }
        "report" -> ReportDialog(
            title = entryName.ifEmpty { null }?.let { stringResource(R.string.community_report) + " · " + it },
            draft = reportDraft,
            onDismiss = {
                dialog = null
                reportDraft = null
            },
        ) { reason, note ->
            dialog = null
            reportDraft = null
            val s = source ?: return@ReportDialog
            val id = target ?: return@ReportDialog
            scope.launch {
                withContext(Dispatchers.IO) { runCatching { Community.report(ctx, s, id, reason, note) } }
                    .onSuccess { message(resources.getString(R.string.community_reported)) }.onFailure {
                        failed(it)
                        if (mayStillWork(it) && dialog == null) {
                            reportDraft = reason to note
                            target = id
                            dialog = "report"
                        }
                    }
            }
        }
        "delete" -> AlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text(stringResource(R.string.community_delete_title, entryName)) },
            text = { Text(stringResource(R.string.community_delete_body)) },
            confirmButton = {
                TextButton(shapes = ButtonDefaults.shapes(), onClick = {
                    dialog = null
                    val s = source ?: return@TextButton
                    val id = target ?: return@TextButton
                    scope.launch {
                        withContext(Dispatchers.IO) { runCatching { Community.delete(ctx, s, id) } }
                            .onSuccess {
                                message(resources.getString(R.string.community_deleted))
                                reload++
                            }.onFailure(::failed)
                    }
                }) { Text(stringResource(R.string.delete)) }
            },
            dismissButton = { TextButton(shapes = ButtonDefaults.shapes(), onClick = { dialog = null }) { Text(stringResource(android.R.string.cancel)) } },
        )
    }
}

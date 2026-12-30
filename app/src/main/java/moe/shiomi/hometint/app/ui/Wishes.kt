// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package moe.shiomi.hometint.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.Resources
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenuPopup
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import java.io.IOException
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.shiomi.hometint.R
import moe.shiomi.hometint.app.CommunityFeature
import moe.shiomi.hometint.app.data.AppEntry
import moe.shiomi.hometint.app.data.Apps
import moe.shiomi.hometint.app.data.Community
import moe.shiomi.hometint.app.data.Previews
import moe.shiomi.hometint.app.data.Store
import moe.shiomi.hometint.app.data.UiTasks
import moe.shiomi.hometint.app.data.Wishes
import moe.shiomi.hometint.app.data.WorkJob
import moe.shiomi.hometint.format.Safe
import moe.shiomi.hometint.format.Versions
import moe.shiomi.hometint.format.bestEffort

/** The wishing well: making a wish, the wishes the user's libraries received, and the user's own with what became of them. */
class WishesActivity : ComposeActivity() {
    @Composable
    override fun Content() = CommunityFeature.Page(this) { WishesScreen(ActivityNav(this)) }

    companion object {
        fun intent(ctx: Context) = Intent(ctx, WishesActivity::class.java)

        fun open(ctx: Context) = ctx.startActivity(intent(ctx))
    }
}

/** Making a wish: to a community library (chosen here unless the page was opened from one), for one app or for several. */
class WishActivity : ComposeActivity() {
    @Composable
    override fun Content() = CommunityFeature.Page(this) {
        WishScreen(ActivityNav(this), intent.getStringExtra(EXTRA_SOURCE), intent.getStringExtra(EXTRA_LIBRARY),
            intent.getStringArrayListExtra(EXTRA_APPS).orEmpty())
    }

    companion object {
        private const val EXTRA_SOURCE = "source"
        private const val EXTRA_LIBRARY = "library"
        private const val EXTRA_APPS = "apps"

        /** [apps]: the packages of the apps to wish for, when they were chosen already. */
        fun open(ctx: Context, source: String? = null, library: String? = null, apps: List<String> = emptyList()) =
            ctx.startActivity(Intent(ctx, WishActivity::class.java).putExtra(EXTRA_SOURCE, source).putExtra(EXTRA_LIBRARY, library)
                .putStringArrayListExtra(EXTRA_APPS, ArrayList(apps)))
    }
}

/** The wishes one of the user's libraries received, and answering them. */
class WishPoolActivity : ComposeActivity() {
    @Composable
    override fun Content() = CommunityFeature.Page(this) { WishPoolScreen(ActivityNav(this), intent.getStringExtra(EXTRA_LIBRARY).orEmpty()) }

    companion object {
        private const val EXTRA_LIBRARY = "library"

        fun intent(ctx: Context, library: String) = Intent(ctx, WishPoolActivity::class.java).putExtra(EXTRA_LIBRARY, library)

        fun open(ctx: Context, library: String) = ctx.startActivity(intent(ctx, library))
    }
}

/** The page whose messages the wishing well shows (a wish made on the page over it is said here). */
private const val PAGE = "wishes"

// ---- shared pieces ---------------------------------------------------------------------------------------------------

private fun Wishes.Status.label() = when (this) {
    Wishes.Status.WAITING -> R.string.wish_waiting
    Wishes.Status.PLANNED -> R.string.wish_planned
    Wishes.Status.GRANTED -> R.string.wish_granted
    Wishes.Status.DECLINED -> R.string.wish_not_planned
    Wishes.Status.REMOVED -> R.string.wish_removed
}

@Composable
private fun WishStatus(status: Wishes.Status) {
    val c = MaterialTheme.colorScheme
    val (container, content) = when (status) {
        Wishes.Status.GRANTED -> c.primaryContainer to c.onPrimaryContainer
        Wishes.Status.PLANNED -> c.tertiaryContainer to c.onTertiaryContainer
        else -> c.surfaceContainerHighest to c.onSurfaceVariant
    }
    StatusLabel(stringResource(status.label()), container, content)
}

/** What is new in the wishing well, for the rows that lead there; null when nothing is. */
@Composable
internal fun wishNews(news: Wishes.News?): String? {
    if (news == null) return null
    return listPhrase(listOfNotNull(
        news.granted.takeIf { it > 0 }?.let { grantedText(news) },
        news.confirm.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.wishes_to_confirm, it, it) },
        news.new.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.wishes_new, it, it) },
    )).ifEmpty { null }
}

@Composable
private fun grantedText(news: Wishes.News) =
    if (news.granted == 1 && news.name.isNotEmpty()) stringResource(R.string.wish_came_true, news.name)
    else pluralStringResource(R.plurals.wishes_came_true, news.granted, news.granted)

/** Said in the community once a wish came true, until the user looks at it: a card like the catalog's own notice, in the primary colour. */
@Composable
internal fun WishGranted(news: Wishes.News, onClick: () -> Unit) {
    Surface(onClick = onClick, color = MaterialTheme.colorScheme.primaryContainer, contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth().padding(top = Spacing.Space200)) {
        Row(Modifier.padding(Spacing.Space200), horizontalArrangement = Arrangement.spacedBy(Spacing.Space150), verticalAlignment = Alignment.CenterVertically) {
            ListIcon(R.drawable.ic_wand_stars)
            Text(grantedText(news), style = MaterialTheme.typography.titleMedium)
        }
    }
}

/** The apps here, read once (off the main thread). */
@Composable
internal fun rememberApps(): List<AppEntry> {
    val ctx = LocalContext.current
    val apps by produceState(Apps.cached().orEmpty()) { value = withContext(Dispatchers.IO) { runCatching { Apps.load(ctx) }.getOrDefault(emptyList()) } }
    return apps
}

/** A wished-for app's picture: the library's [icon] for it, else its own icon when it is installed, else its initial. */
@Composable
internal fun WishIcon(name: String, app: AppEntry?, source: String, icon: Wishes.Icon? = null) {
    val ctx = LocalContext.current
    val px = with(LocalDensity.current) { Spacing.Space700.roundToPx() }
    when {
        icon != null -> PreviewImage("wish:${icon.url}:$px", Spacing.Space700) { Community.icon(ctx, source, icon.url, icon.mono, px) }
        app != null -> PreviewImage("drawer:${app.activityTarget}", Spacing.Space700) { Previews.drawerIcon(ctx, app, px) }
        else -> Box(Modifier.size(Spacing.Space700), contentAlignment = Alignment.Center) { Monogram(name, LIST_AVATAR) }
    }
}

@Composable
internal fun PageState(failed: Throwable?, retry: () -> Unit) {
    if (failed != null) EmptyState(communityError(LocalResources.current, failed), R.drawable.ic_error, error = true) {
        FilledTonalButton(shapes = ButtonDefaults.shapes(), onClick = retry) { Text(stringResource(R.string.retry)) }
    } else {
        val loading = stringResource(R.string.loading)
        Box(Modifier.fillMaxWidth().padding(top = Spacing.Space700), contentAlignment = Alignment.Center) {
            LoadingIndicator(Modifier.semantics { contentDescription = loading })
        }
    }
}

internal fun signedOut(e: Throwable?) = e is Community.ApiException && e.code == "signed_out"

// ---- the wishing well ------------------------------------------------------------------------------------------------

@Composable
internal fun WishesScreen(nav: Nav) {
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
    var wishes by remember(login) { mutableStateOf<List<Wishes.Wish>?>(null) }
    var pools by remember(login) { mutableStateOf(emptyList<Wishes.Pool>()) }
    var failedLoad by remember(login) { mutableStateOf<Throwable?>(null) }
    LaunchedEffect(reload, resumed, login) {
        if (login == null) return@LaunchedEffect
        failedLoad = null
        withContext(Dispatchers.IO) { runCatching { Wishes.mine(ctx, source) to Wishes.pools(ctx, source) } }.onSuccess { (w, p) ->
            wishes = w
            pools = p
            // (Shown now: what came true is told once.)
            if (w.any { it.new }) withContext(Dispatchers.IO) { bestEffort { Wishes.seen(ctx, source, received = false) } }
        }.onFailure { if (signedOut(it)) reload++ else if (wishes == null) failedLoad = it }
    }
    fun failed(e: Throwable) {
        if (signedOut(e)) reload++
        UiTasks.say(held, UiTasks.Message({ communityError(it, e) }, dismissible = true))
    }
    fun withdraw(w: Wishes.Wish) {
        scope.launch {
            withContext(Dispatchers.IO) { runCatching { Wishes.withdraw(ctx, source, w.id) } }.onSuccess {
                wishes = wishes?.filter { it.id != w.id }
                snackbar.currentSnackbarData?.dismiss()
                val r = snackbar.showSnackbar(res.getString(R.string.wish_withdrawn), actionLabel = res.getString(R.string.undo), duration = SnackbarDuration.Long)
                if (r == SnackbarResult.ActionPerformed) {
                    withContext(Dispatchers.IO) { runCatching { Wishes.restore(ctx, source, w.id) } }.onFailure(::failed)
                    reload++
                }
            }.onFailure(::failed)
        }
    }
    // Getting the version a wish came true in: downloaded outside the page, then its preview opens (as from the catalog).
    val job = "wish_download"
    OpenHeld(held) { failed(it) }
    fun download(w: Wishes.Wish) {
        val app = ctx.applicationContext
        val title = w.libraryTitle(locale)
        UiTasks.start("$job:${w.id}", { report ->
            // (Goes on when HomeTint is left.)
            WorkJob.during(app) {
                val e = Community.library(app, source, w.library)
                val f = Community.download(app, source, e) { p -> report(UiTasks.Progress(fraction = (p * 100).toInt() / 100f)) }
                ImportPreviewActivity.intent(app, Community.uriOf(app, f), title, e.id, e.owner, e.ownerName, e.ownerAvatar)
            }
        }) { r -> r.onSuccess { UiTasks.opens[held] = it }.onFailure(::failed) }
    }
    val downloading = UiTasks.running.keys.any { it.startsWith("$job:") }
    val here = remember(Store.tick.intValue) { Store.config.libraries.filter { it.community != null && Community.cameFrom(ctx, it) == source }.groupBy { it.community } }
    val apps = rememberApps()
    val byPackage = remember(apps) { apps.distinctBy { it.pkg }.associateBy { it.pkg } }
    var reporting by rememberSaveable { mutableStateOf<String?>(null) }
    reporting?.let { id ->
        ReasonReport({ reporting = null }) { reason, note ->
            scope.launch {
                withContext(Dispatchers.IO) { runCatching { Wishes.reportReason(ctx, source, id, reason, note) } }
                    .onSuccess { UiTasks.say(held, UiTasks.Message({ it.getString(R.string.community_reported) }, long = false)) }.onFailure(::failed)
            }
        }
    }
    val receivedHeader = stringResource(R.string.wishes_received)
    val mineHeader = stringResource(R.string.wishes_mine)

    @Composable
    fun WishRow(w: Wishes.Wish, shapes: androidx.compose.material3.ListItemShapes) {
        // (Came true in a version newer than the one here, or the library isn't here: got from here.)
        val local = here[w.library].orEmpty()
        val get = w.status == Wishes.Status.GRANTED && w.listed && local.none { (Versions.compare(it.version, w.version) ?: if (it.version == w.version) 0 else -1) >= 0 }
        SegmentedListItem(
            verticalAlignment = listItemAlignment(),
            shapes = shapes,
            colors = segmentedColors(),
            leadingContent = { WishIcon(w.name, byPackage[w.app], source) },
            supportingContent = {
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.Space50)) {
                    Text(detailed(w.libraryTitle(locale), w.version.takeIf { w.status == Wishes.Status.GRANTED && it.isNotEmpty() }?.let { stringResource(R.string.version_value, it) }).orEmpty())
                    WishStatus(w.status)
                    if (w.reason.isNotEmpty()) Text(stringResource(R.string.author_reason, w.reason))
                    if (get) FilledTonalButton(shapes = ButtonDefaults.shapes(), enabled = !downloading, onClick = { download(w) }) {
                        Text(stringResource(if ("$job:${w.id}" in UiTasks.running) R.string.downloading else if (local.isEmpty()) R.string.install else R.string.update_library))
                    }
                }
            },
            trailingContent = trailing(shortDay(ctx, w.at)) {
                ActionsMenu(buildList {
                    if (w.listed) add(Triple(R.string.library_view_community, R.drawable.ic_reviews) { CommunityLibraryActivity.open(ctx, w.library, source, w.libraryTitle(locale)) })
                    add(if (w.status.open) Triple(R.string.wish_withdraw, R.drawable.ic_undo) { withdraw(w) } else Triple(R.string.delete, R.drawable.ic_delete) { withdraw(w) })
                    if (w.reason.isNotEmpty()) add(Triple(R.string.report_reason, R.drawable.ic_error) { reporting = w.id })
                })
            },
        ) { Text(w.name) }
    }

    Page(title = stringResource(R.string.wishes), onBack = nav.back, snackbar = snackbar) {
        val list = wishes
        group(null, if (login == null) 2 else 1, id = "make") { i, shapes ->
            if (i == 0) NavItem(R.drawable.ic_wand_stars, stringResource(R.string.wish_make), null, shapes) { WishActivity.open(ctx, source) }
            else NavItem(R.drawable.ic_account_circle, stringResource(R.string.wishes_sign_in), null, shapes) { CommunityFeature.signIn(ctx) }
        }
        if (login == null) return@Page
        if (list == null) {
            item(contentType = "loading") { PageState(failedLoad) { reload++ } }
            return@Page
        }
        group(receivedHeader, pools.size, key = { pools[it].library }, id = "pools") { i, shapes ->
            val p = pools[i]
            NavItem(R.drawable.ic_collections, p.title(locale), when {
                p.confirm > 0 || p.new > 0 -> listPhrase(listOfNotNull(
                    pluralStringResource(R.plurals.wishes_to_confirm, p.confirm, p.confirm).takeIf { p.confirm > 0 },
                    pluralStringResource(R.plurals.wishes_new, p.new, p.new).takeIf { p.new > 0 },
                ))
                p.on -> null
                else -> stringResource(R.string.err_wishes_off)
            }, shapes, trailing = pluralStringResource(R.plurals.wishes_count, p.open, p.open).takeIf { p.open > 0 }) { WishPoolActivity.open(ctx, p.library) }
        }
        if (list.isEmpty() && pools.isEmpty()) item(contentType = "empty", key = "none") { EmptyState(stringResource(R.string.wishes_none), R.drawable.ic_wand_stars) }
        else group(mineHeader, list.size, key = { list[it].id }, id = "mine") { i, shapes -> WishRow(list[i], shapes) }
    }
}

// ---- making a wish ---------------------------------------------------------------------------------------------------

@Composable
internal fun WishScreen(nav: Nav, sourceArg: String?, fixed: String?, packages: List<String> = emptyList()) {
    val ctx = LocalContext.current
    val locale = LocalConfiguration.current.locales[0]
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current
    val source = remember { sourceArg ?: Community.current(ctx) }
    if (source == null || (fixed != null && !Community.isId(fixed))) {
        LaunchedEffect(Unit) { nav.back?.invoke() }
        return
    }
    val held = heldKey("wish")
    val well = heldKey(PAGE)
    HeldMessages(held, snackbar)
    val resumed = LocalResumeCount.current
    var reload by remember { mutableIntStateOf(0) }
    val login = remember(resumed, reload) { Community.login(ctx, source) }
    var catalog by remember { mutableStateOf<List<Community.Entry>?>(null) }
    var failedLoad by remember { mutableStateOf<Throwable?>(null) }
    LaunchedEffect(reload) {
        failedLoad = null
        withContext(Dispatchers.IO) {
            runCatching { if (fixed != null) listOf(Community.library(ctx, source, fixed)) else Community.catalog(ctx, source).entries }
        }.onSuccess { catalog = it }.onFailure { if (catalog == null) failedLoad = it }
    }
    // The libraries to wish to: those here first, then the most recently updated.
    val libraries = remember(catalog, login) {
        val installed = Store.config.libraries.filter { Community.cameFrom(ctx, it) == source }.mapNotNullTo(HashSet()) { it.community }
        catalog.orEmpty().filter { Wishes.takes(it, login) }
            .sortedWith(compareByDescending<Community.Entry> { it.id in installed }.thenByDescending { it.updated }) to installed
    }
    var picked by rememberSaveable { mutableStateOf(fixed) }
    // (Nothing to choose: the only library there is, or the only one of them here.)
    val chosen = libraries.first.firstOrNull { it.id == picked } ?: libraries.first.singleOrNull() ?: libraries.first.filter { it.id in libraries.second }.singleOrNull()
    val text = rememberTextFieldState()
    // The app chosen from the suggestions, while the text is still its name.
    var app by rememberSaveable { mutableStateOf<Pair<String, String>?>(null) }
    val entries = rememberApps()
    val apps = remember(entries) { entries.map { Wishes.App(it.label, it.pkg) } }
    val byPackage = remember(entries) { entries.distinctBy { it.pkg }.associateBy { it.pkg } }
    // Chosen before the page opened: several are wished for together, a single one is as if chosen here.
    var several by rememberSaveable { mutableStateOf(packages.takeIf { it.size > 1 }.orEmpty()) }
    val wanted = several.map { Wishes.App(byPackage[it]?.label ?: it, it) }
    var filled by rememberSaveable { mutableStateOf(packages.size != 1) }
    LaunchedEffect(byPackage) {
        val only = byPackage[packages.singleOrNull()] ?: return@LaunchedEffect
        if (!filled) {
            text.setTextAndPlaceCursorAtEnd(only.label)
            app = only.label to only.pkg
        }
        filled = true
    }
    val typed = text.text.toString()
    val name = Safe.text(typed, Wishes.NAME_MAX).trim()
    val exact = app?.takeIf { it.first == typed }
    val suggestions = remember(typed, apps, exact) { if (exact != null) emptyList() else Wishes.suggest(typed, apps) }
    var choosing by rememberSaveable { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    // Sent as soon as the user is signed in.
    var pending by rememberSaveable { mutableStateOf(false) }
    // Sent as soon as the library is chosen.
    var awaiting by rememberSaveable { mutableStateOf(false) }
    var asked by remember { mutableStateOf<Wishes.Check?>(null) }
    // Of several: those there is no need to wish for (and why), and the others.
    var known by remember { mutableStateOf<Pair<List<Pair<Wishes.App, Int>>, List<Wishes.App>>?>(null) }

    fun failed(e: Throwable) {
        if (signedOut(e)) reload++
        UiTasks.say(held, UiTasks.Message({ communityError(it, e) }, dismissible = true))
    }
    val signIn = rememberSignIn(source, onError = {
        pending = false
        failed(it)
    }) { reload++ }

    /** Back in the wishing well, where the wishes are now. */
    fun done(message: (Resources) -> String) {
        UiTasks.say(well, UiTasks.Message(message, long = false))
        ctx.startActivity(WishesActivity.intent(ctx).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
        nav.back?.invoke()
    }

    /** Wishes for [these] in library [l], those made leaving the list; without [sure], first says which needn't be. */
    fun sendAll(l: Community.Entry, these: List<Wishes.App>, sure: Boolean) {
        busy = true
        var made = 0
        scope.launch {
            withContext(Dispatchers.IO) {
                runCatching {
                    val said = if (sure) emptyList() else these.mapNotNull { a ->
                        val c = Wishes.check(ctx, source, l.id, a.label.take(Wishes.NAME_MAX), a.pkg)
                        val why = when {
                            c.mine != null -> R.string.wish_already
                            c.has != null && c.exact -> R.string.wish_in_library
                            c.declined -> R.string.wish_not_planned
                            else -> null
                        }
                        why?.let { a to it }
                    }
                    if (said.isEmpty()) these.forEach { a ->
                        Wishes.make(ctx, source, l.id, a.label.take(Wishes.NAME_MAX), a.pkg)
                        made++
                    }
                    said
                }
            }.onSuccess { said ->
                if (said.isEmpty()) done { it.getQuantityString(R.plurals.wishes_made, made, made) }
                else known = said to these - said.map { it.first }.toSet()
            }.onFailure {
                // (Those made until then are.)
                several = several - these.take(made).map { a -> a.pkg }.toSet()
                failed(it)
            }
            busy = false
        }
    }

    /** Sends the wish; without [sure], only once there is nothing to say about it first. */
    fun send(sure: Boolean) {
        if (busy || (wanted.isEmpty() && name.none { it.isLetterOrDigit() })) return
        keyboard?.hide()
        val l = chosen
        if (l == null) {
            awaiting = true
            choosing = true
            return
        }
        if (login == null) {
            pending = true
            return signIn.start()
        }
        if (wanted.isNotEmpty()) return sendAll(l, wanted, sure)
        val pkg = exact?.second ?: Wishes.packageOf(name, apps)
        busy = true
        scope.launch {
            withContext(Dispatchers.IO) {
                runCatching {
                    val check = if (sure) null else Wishes.check(ctx, source, l.id, name, pkg)
                    if (check != null && (check.has != null || check.mine != null || check.declined || check.others.isNotEmpty())) check
                    else null.also { Wishes.make(ctx, source, l.id, name, pkg) }
                }
            }.onSuccess { check ->
                if (check != null) asked = check
                else done { it.getString(R.string.wish_made, name) }
            }.onFailure(::failed)
            busy = false
        }
    }
    LaunchedEffect(chosen, choosing) {
        if (choosing) return@LaunchedEffect
        if (awaiting && chosen != null) send(sure = false)
        awaiting = false
    }
    LaunchedEffect(login, chosen, pending) {
        if (pending && login != null && catalog != null) {
            pending = false
            send(sure = false)
        }
    }

    val installedHeader = stringResource(R.string.wish_installed)
    Page(title = stringResource(R.string.wish_make), onBack = nav.back, snackbar = snackbar) {
        if (catalog == null) {
            item(contentType = "loading") { PageState(failedLoad) { reload++ } }
            return@Page
        }
        if (libraries.first.isEmpty()) {
            item(contentType = "empty") {
                EmptyState(stringResource(if (fixed != null) R.string.err_wishes_off else R.string.wishes_no_library), R.drawable.ic_wand_stars)
            }
            return@Page
        }
        group(null, 1, id = "library") { _, shapes ->
            if (chosen == null) NavItem(R.drawable.ic_collections, stringResource(R.string.wish_choose_library), null, shapes) { choosing = true }
            else {
                val px = with(LocalDensity.current) { Spacing.Space700.roundToPx() }
                val leading = @Composable {
                    if (chosen.previews.isNotEmpty()) PreviewImage("community:${chosen.sha256}:$px:${chosen.previewKinds.joinToString()}:false", Spacing.Space700) {
                        Community.picture(ctx, source, chosen, px)
                    } else Box(Modifier.size(Spacing.Space700), contentAlignment = Alignment.Center) { ListIcon(R.drawable.ic_collections) }
                }
                val who = @Composable { Text(chosen.who.orEmpty()) }
                if (fixed != null || libraries.first.size == 1) SegmentedListItem(verticalAlignment = listItemAlignment(), shapes = shapes, colors = segmentedColors(),
                    leadingContent = leading, supportingContent = who) { Text(chosen.title(locale)) }
                else SegmentedListItem(onClick = { choosing = true }, onLongClick = null, verticalAlignment = listItemAlignment(), shapes = shapes, colors = segmentedColors(),
                    leadingContent = leading, supportingContent = who, trailingContent = { ListIcon(R.drawable.ic_edit) }) { Text(chosen.title(locale)) }
            }
        }
        if (wanted.isNotEmpty()) {
            group(null, wanted.size, key = { wanted[it].pkg }, id = "several") { i, shapes ->
                val a = wanted[i]
                SegmentedListItem(
                    verticalAlignment = listItemAlignment(), shapes = shapes, colors = segmentedColors(),
                    leadingContent = { WishIcon(a.label, byPackage[a.pkg], source) },
                    trailingContent = {
                        TooltipIconButton(R.drawable.ic_close, stringResource(R.string.wish_remove_app, a.label), enabled = !busy) {
                            several = several - a.pkg
                            if (several.isEmpty()) nav.back?.invoke()
                        }
                    },
                ) { Text(a.label) }
            }
            item(contentType = "button", key = "send") {
                Box(Modifier.fillMaxWidth().padding(top = Spacing.Space150), contentAlignment = Alignment.CenterEnd) {
                    Button(shapes = ButtonDefaults.shapes(), enabled = !busy && !signIn.busy, onClick = { send(sure = false) }) { Text(stringResource(R.string.wish_send)) }
                }
            }
            return@Page
        }
        item(contentType = "field", key = "field") {
            val focus = remember { FocusRequester() }
            Column(Modifier.fillMaxWidth().padding(top = Spacing.Space200), verticalArrangement = Arrangement.spacedBy(Spacing.Space150)) {
                OutlinedTextField(
                    state = text,
                    label = { Text(stringResource(R.string.wish_app)) },
                    lineLimits = TextFieldLineLimits.SingleLine,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    onKeyboardAction = { send(sure = false) },
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                )
                Button(shapes = ButtonDefaults.shapes(), enabled = name.any { it.isLetterOrDigit() } && !busy && !signIn.busy,
                    onClick = { send(sure = false) }, modifier = Modifier.align(Alignment.End)) { Text(stringResource(R.string.wish_send)) }
            }
            var focused by rememberSaveable { mutableStateOf(false) }
            LaunchedEffect(Unit) {
                if (!focused && packages.isEmpty()) focus.requestFocus()
                focused = true
            }
        }
        group(installedHeader, suggestions.size, key = { suggestions[it].pkg }, id = "suggestions") { i, shapes ->
            val s = suggestions[i]
            SegmentedListItem(
                verticalAlignment = listItemAlignment(),
                onClick = {
                    text.setTextAndPlaceCursorAtEnd(s.label)
                    app = s.label to s.pkg
                },
                shapes = shapes, colors = segmentedColors(),
                leadingContent = { WishIcon(s.label, byPackage[s.pkg], source) },
                supportingContent = { Text(s.pkg) },
            ) { Text(s.label) }
        }
    }

    if (choosing) AlertDialog(
        onDismissRequest = { choosing = false },
        title = { Text(stringResource(R.string.wish_choose_library)) },
        text = {
            LazyColumn(Modifier.selectableGroup()) {
                items(libraries.first, key = { it.id }) { l ->
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = Spacing.Space700).selectable(selected = l.id == chosen?.id, role = Role.RadioButton, onClick = {
                            picked = l.id
                            choosing = false
                        }),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = l.id == chosen?.id, onClick = null)
                        Column(Modifier.weight(1f).padding(start = Spacing.Space150)) {
                            Text(l.title(locale), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
                            Text(l.who.orEmpty(), style = MaterialTheme.typography.bodyMedium)
                        }
                        if (l.id in libraries.second) Text(stringResource(R.string.installed), Modifier.padding(start = Spacing.Space100), style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        },
        confirmButton = { TextButton(shapes = ButtonDefaults.shapes(), onClick = { choosing = false }) { Text(stringResource(android.R.string.cancel)) } },
    )
    known?.let { (said, others) ->
        KnownDialog(said, others.size, onLibrary = chosen?.let { l ->
            {
                known = null
                CommunityLibraryActivity.open(ctx, l.id, source, l.title(locale))
            }
        }, onDismiss = { known = null }) {
            known = null
            several = others.map { it.pkg }
            chosen?.let { sendAll(it, others, sure = true) }
        }
    }
    val check = asked
    if (check != null && chosen != null) CheckDialog(check, name, source, chosen,
        outdated = Store.config.libraries.any { it.community == chosen.id && Community.cameFrom(ctx, it) == source && (Versions.compare(it.version, chosen.version) ?: 0) < 0 }, onDismiss = { asked = null }, onMine = {
        asked = null
        WishesActivity.open(ctx)
        nav.back?.invoke()
    }) {
        asked = null
        send(sure = true)
    }
}

/** Of several apps to wish for, those that needn't be ([said], with why), and wishing for the [others]; none left: the way to the library that has them. */
@Composable
private fun KnownDialog(said: List<Pair<Wishes.App, Int>>, others: Int, onLibrary: (() -> Unit)?, onDismiss: () -> Unit, onOthers: () -> Unit) {
    val look = onLibrary?.takeIf { others == 0 && said.any { it.second == R.string.wish_in_library } }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.wishes_known)) },
        text = {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(Spacing.Space150)) {
                items(said, key = { it.first.pkg }) { (a, why) ->
                    Column(Modifier.fillMaxWidth()) {
                        Text(a.label, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
                        Text(stringResource(why), style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        },
        confirmButton = {
            if (others > 0) TextButton(shapes = ButtonDefaults.shapes(), onClick = onOthers) { Text(pluralStringResource(R.plurals.wishes_rest, others, others)) }
            else TextButton(shapes = ButtonDefaults.shapes(), onClick = look ?: onDismiss) { Text(stringResource(if (look == null) R.string.close else R.string.library_view_community)) }
        },
        dismissButton = if (others > 0 || look != null) ({
            TextButton(shapes = ButtonDefaults.shapes(), onClick = onDismiss) { Text(stringResource(if (others > 0) android.R.string.cancel else R.string.close)) }
        }) else null,
    )
}

/**
 * What there is to say about a wish for [name] before it is made ([Wishes.Check]); [onWish]: made all the same. When
 * [library] has the app already, the way to it (on its page, where it is installed or updated).
 */
@Composable
private fun CheckDialog(check: Wishes.Check, name: String, source: String, library: Community.Entry, outdated: Boolean, onDismiss: () -> Unit, onMine: () -> Unit, onWish: () -> Unit) {
    val ctx = LocalContext.current
    val mine = check.mine
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(stringResource(when {
                mine != null -> R.string.wish_mine
                check.has != null -> if (check.exact) R.string.wish_has else R.string.wish_has_guess
                check.declined -> R.string.wish_declined
                else -> R.string.wish_others
            }, mine?.name ?: name))
        },
        text = when {
            mine != null -> ({ Row { WishStatus(mine.status) } })
            check.has != null -> ({
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.Space150)) {
                    if (check.icons.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.Space200)) {
                        check.icons.forEach { WishIcon(name, null, source, it) }
                    }
                    Text(check.has)
                    val locale = LocalConfiguration.current.locales[0]
                    FilledTonalButton(shapes = ButtonDefaults.shapes(), onClick = {
                        onDismiss()
                        CommunityLibraryActivity.open(ctx, library.id, source, library.title(locale))
                    }) { Text(stringResource(if (outdated) R.string.update_library else R.string.library_view_community)) }
                }
            })
            check.others.isNotEmpty() -> ({
                Column {
                    check.others.forEach { (id, title) ->
                        Box(Modifier.fillMaxWidth().heightIn(min = Spacing.Space600).clickable(role = Role.Button) { CommunityLibraryActivity.open(ctx, id, source, title) },
                            contentAlignment = Alignment.CenterStart) {
                            Text(title, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            })
            else -> null
        },
        confirmButton = {
            if (mine != null) TextButton(shapes = ButtonDefaults.shapes(), onClick = onMine) { Text(stringResource(R.string.wishes_mine)) }
            else TextButton(shapes = ButtonDefaults.shapes(), onClick = onWish) { Text(stringResource(R.string.wish_anyway)) }
        },
        dismissButton = { TextButton(shapes = ButtonDefaults.shapes(), onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) } },
    )
}

// ---- the wishes a library received -----------------------------------------------------------------------------------

/** [rows] as CSV (RFC 4180; with a byte order mark, by which spreadsheets know it is UTF-8). A name that would be a formula there is text. */
internal fun csv(rows: List<List<String>>): String = "\uFEFF" + rows.joinToString("") { row ->
    row.joinToString(",", postfix = "\r\n") { v ->
        val text = if (v.firstOrNull() in FORMULA) "'$v" else v
        if (text.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) "\"" + text.replace("\"", "\"\"") + "\"" else text
    }
}

private val FORMULA = setOf('=', '+', '-', '@', '\t', '\r')

/** What an author can say of a wish, by its answer's name at the server. */
private val ANSWERS = listOf(
    Triple("plan", R.string.wish_mark_planned, Wishes.Status.PLANNED),
    Triple("grant", R.string.wish_mark_granted, Wishes.Status.GRANTED),
    Triple("decline", R.string.wish_mark_declined, Wishes.Status.DECLINED),
    Triple("reopen", R.string.wish_reopen, Wishes.Status.WAITING),
)

private fun answerIcon(action: String) = when (action) {
    "plan" -> R.drawable.ic_schedule
    "grant" -> R.drawable.ic_check_circle
    "decline" -> R.drawable.ic_block
    else -> R.drawable.ic_undo
}

@Composable
internal fun WishPoolScreen(nav: Nav, library: String) {
    val ctx = LocalContext.current
    val locale = LocalConfiguration.current.locales[0]
    val res = LocalResources.current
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
    var pool by remember { mutableStateOf<Wishes.Pool?>(null) }
    var failedLoad by remember { mutableStateOf<Throwable?>(null) }
    LaunchedEffect(reload, resumed) {
        failedLoad = null
        withContext(Dispatchers.IO) { runCatching { Wishes.pool(ctx, source, library) } }.onSuccess {
            pool = it
            if (it.new > 0) withContext(Dispatchers.IO) { bestEffort { Wishes.seen(ctx, source, received = true) } }
        }.onFailure { if (signedOut(it)) nav.back?.invoke() else if (pool == null) failedLoad = it }
    }
    var busy by remember { mutableStateOf(false) }
    // The wishes the last version may have granted that the author unticked (all are ticked beforehand).
    var unticked by rememberSaveable { mutableStateOf(listOf<String>()) }
    var filter by rememberSaveable { mutableStateOf<Wishes.Status?>(null) }
    var choosing by rememberSaveable { mutableStateOf(false) }
    var chosen by rememberSaveable { mutableStateOf(listOf<String>()) }
    var reporting by rememberSaveable { mutableStateOf<String?>(null) }
    var draft by rememberSaveable { mutableStateOf<Pair<String, String>?>(null) }
    fun stopChoosing() {
        choosing = false
        chosen = emptyList()
    }
    BackHandler(choosing) { stopChoosing() }

    fun message(text: String) = scope.launch {
        snackbar.currentSnackbarData?.dismiss()
        snackbar.showSnackbar(text, withDismissAction = true, duration = SnackbarDuration.Long)
    }
    fun failed(e: Throwable) {
        message(communityError(res, e))
        reload++
    }
    fun answer(changes: Map<String, String>, reason: String = "") {
        if (busy || changes.isEmpty()) return
        busy = true
        stopChoosing()
        scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { Wishes.answer(ctx, source, library, changes, reason) } }
            busy = false
            r.onSuccess { p ->
                pool = p
                val undo = p.undo ?: return@onSuccess
                snackbar.currentSnackbarData?.dismiss()
                val text = if (changes.values.all { it == "delete" }) R.plurals.wishes_deleted else R.plurals.wishes_changed
                val a = snackbar.showSnackbar(res.getQuantityString(text, p.changed, p.changed), actionLabel = res.getString(R.string.undo), duration = SnackbarDuration.Long)
                if (a == SnackbarResult.ActionPerformed) {
                    withContext(Dispatchers.IO) { runCatching { Wishes.undo(ctx, source, library, undo) } }.onSuccess { pool = it }.onFailure(::failed)
                }
            }.onFailure(::failed)
        }
    }
    fun take(on: Boolean) {
        if (busy) return
        busy = true
        scope.launch {
            withContext(Dispatchers.IO) { runCatching { Wishes.take(ctx, source, library, on) } }.onSuccess { pool = it }.onFailure(::failed)
            busy = false
        }
    }
    val entries = rememberApps()
    val byPackage = remember(entries) { entries.distinctBy { it.pkg }.associateBy { it.pkg } }
    val p = pool
    val asked = p?.rows.orEmpty().filter { it.maybe != null }
    // (What still waits for the author first; then as the server orders them, the most wished for first.)
    val rest = p?.rows.orEmpty().filter { it.maybe == null }.sortedByDescending { it.status.open }
    val statuses = Wishes.Status.entries.filter { s -> rest.any { it.status == s } }
    // (The last one of its state answered: every wish again.)
    val shownFilter = filter?.takeIf { it in statuses }
    val shown = rest.filter { shownFilter == null || it.status == shownFilter }
    val confirmHeader = stringResource(R.string.wishes_confirm_header)
    var declining by rememberSaveable { mutableStateOf<List<String>?>(null) }
    declining?.let { ids -> DeclineDialog(R.string.wish_mark_declined, { declining = null }) { why -> answer(ids.associateWith { "decline" }, why) } }
    // The list as it is shown, for elsewhere: a line an app, its name, package and how many wish for it.
    fun listed() = shown.map { listOf(it.name, it.app, it.count.toString()) }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val head = listOf(res.getString(R.string.wish_app), res.getString(R.string.app_package), res.getString(R.string.wishes_number))
        val text = csv(listOf(head) + listed())
        scope.launch {
            withContext(Dispatchers.IO) { runCatching { ctx.contentResolver.openOutputStream(uri, "wt")?.use { it.write(text.toByteArray()) } ?: throw IOException("no stream") } }
                .onSuccess { message(res.getString(R.string.list_exported)) }.onFailure { message(res.getString(R.string.export_failed)) }
        }
    }
    fun copy() {
        val text = listed().joinToString("\n") { it.joinToString("\t") }
        ctx.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText(res.getString(R.string.wishes), text))
    }

    fun actionsFor(rows: List<Wishes.Row>): List<Triple<Int, Int, () -> Unit>> =
        ANSWERS.filter { (_, _, status) -> rows.any { it.status != status } }.map { (action, label, _) ->
            Triple(label, answerIcon(action)) { if (action == "decline") declining = rows.map { it.id } else answer(rows.associate { it.id to action }) }
        } + Triple(R.string.delete, R.drawable.ic_delete) { answer(rows.associate { it.id to "delete" }) }

    @Composable
    fun Row(r: Wishes.Row, shapes: androidx.compose.material3.ListItemShapes) {
        val leading = @Composable { WishIcon(r.name, byPackage[r.app], source, r.icons.firstOrNull { !it.mono } ?: r.icons.firstOrNull()) }
        val supporting = @Composable {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.Space50)) {
                if (r.app.isNotEmpty()) Text(r.app)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.Space50), verticalArrangement = Arrangement.spacedBy(Spacing.Space50)) {
                    WishStatus(r.status)
                    // (Wished for although it is there: a newer icon, perhaps.)
                    if (r.has && r.status.open) StatusLabel(stringResource(R.string.wish_in_library), MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.colorScheme.onSecondaryContainer)
                }
                if (r.reason.isNotEmpty()) Text(stringResource(R.string.author_reason, r.reason))
            }
        }
        val count = pluralStringResource(R.plurals.wishes_count, r.count, r.count)
        if (choosing) {
            val on = r.id in chosen
            SegmentedListItem(
                checked = on,
                onCheckedChange = {
                    chosen = if (on) chosen - r.id else chosen + r.id
                    if (chosen.isEmpty()) choosing = false
                },
                verticalAlignment = listItemAlignment(), shapes = shapes, colors = segmentedColors(), leadingContent = leading, supportingContent = supporting,
                trailingContent = trailing(count) { Checkbox(checked = on, onCheckedChange = null) },
            ) { Text(r.name) }
            return
        }
        var menu by remember { mutableStateOf(false) }
        SegmentedListItem(
            verticalAlignment = listItemAlignment(),
            onClick = { menu = true },
            onLongClick = {
                choosing = true
                chosen = listOf(r.id)
            },
            onLongClickLabel = stringResource(R.string.select),
            enabled = !busy,
            shapes = shapes, colors = segmentedColors(), leadingContent = leading, supportingContent = supporting,
            trailingContent = trailing(count) {
                Box {
                    TooltipIconButton(R.drawable.ic_more_vert, stringResource(R.string.more_choices), enabled = !busy) { menu = true }
                    DropdownMenuPopup(expanded = menu, onDismissRequest = { menu = false }) {
                        ActionItems(actionsFor(listOf(r)) + Triple(R.string.community_report, R.drawable.ic_error) { reporting = r.id }) { menu = false }
                    }
                }
            },
        ) { Text(r.name) }
    }

    fun LazyListScope.confirm() {
        val versions = asked.mapNotNull { it.maybe?.version }.distinct()
        group(confirmHeader, asked.size, key = { asked[it].id }, id = "confirm") { i, shapes ->
            val r = asked[i]
            val m = r.maybe ?: return@group
            val on = r.id !in unticked
            SegmentedListItem(
                checked = on,
                onCheckedChange = { unticked = if (on) unticked + r.id else unticked - r.id },
                enabled = !busy,
                verticalAlignment = listItemAlignment(), shapes = shapes, colors = segmentedColors(),
                leadingContent = { WishIcon(r.name, byPackage[m.app], source, r.icons.firstOrNull { !it.mono } ?: r.icons.firstOrNull()) },
                supportingContent = detailed(if (m.exact) m.app.ifEmpty { null } else stringResource(R.string.wish_guess, m.app),
                    stringResource(R.string.version_value, m.version).takeIf { versions.size > 1 && m.version.isNotEmpty() })?.let { { Text(it) } },
                trailingContent = trailing(pluralStringResource(R.plurals.wishes_count, r.count, r.count)) { Checkbox(checked = on, onCheckedChange = null) },
            ) { Text(r.name) }
        }
        if (asked.isNotEmpty()) item(contentType = "button", key = "confirm") {
            Box(Modifier.fillMaxWidth().padding(top = Spacing.Space150), contentAlignment = Alignment.CenterEnd) {
                // (What was unticked stays so: an Undo asks again.)
                Button(shapes = ButtonDefaults.shapes(), enabled = !busy, onClick = { answer(asked.associate { it.id to if (it.id in unticked) "keep" else "grant" }) }) { Text(stringResource(R.string.wishes_confirm)) }
            }
        }
    }

    val bar: (@Composable () -> Unit)? = if (!choosing) null else ({
        val rows = rest.filter { it.id in chosen }
        TopAppBar(
            title = { Text(pluralStringResource(R.plurals.selected_count, chosen.size, chosen.size), modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) },
            navigationIcon = { BackButton(::stopChoosing, R.drawable.ic_close, stringResource(R.string.close)) },
            actions = {
                if (chosen.toSet() != shown.map { it.id }.toSet()) TextButton(shapes = ButtonDefaults.shapes(), onClick = { chosen = shown.map { it.id } }) { Text(stringResource(R.string.select_all)) }
                var menu by remember { mutableStateOf(false) }
                if (chosen.isNotEmpty()) Box {
                    TooltipIconButton(R.drawable.ic_edit, stringResource(R.string.edit), TooltipAnchorPosition.Below) { menu = true }
                    DropdownMenuPopup(expanded = menu, onDismissRequest = { menu = false }) { ActionItems(actionsFor(rows)) { menu = false } }
                }
            },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = pageColor(), scrolledContainerColor = pageColor()),
        )
    })
    Page(title = p?.title(locale) ?: stringResource(R.string.wishes), onBack = nav.back, snackbar = snackbar, contextBar = bar, actions = {
        if (shown.isNotEmpty()) {
            TooltipIconButton(R.drawable.ic_checklist, stringResource(R.string.select), TooltipAnchorPosition.Below) { choosing = true }
            ActionsMenu(listOf(
                Triple(R.string.copy_list, R.drawable.ic_content_copy) { copy() },
                Triple(R.string.export_list, R.drawable.ic_download) { export.launch("wishes.csv") },
            ))
        }
    }) {
        if (p == null) {
            item(contentType = "loading") { PageState(failedLoad) { reload++ } }
            return@Page
        }
        confirm()
        if (p.rows.isNotEmpty()) item(contentType = "figures", key = "figures") {
            Figures(listOf(
                p.open.toLong() to R.string.wishes_open,
                p.apps.toLong() to R.string.wishes_apps,
                p.recent.toLong() to R.string.stats_last_30,
                p.granted.toLong() to R.string.wish_granted,
            ), Modifier.fillMaxWidth().padding(horizontal = Spacing.Space200).padding(top = Spacing.Space200))
        }
        group(null, 1, id = "take") { _, shapes -> SettingItem(R.drawable.ic_wand_stars, stringResource(R.string.wishes_take), null, p.on, shapes, enabled = !busy, onChange = ::take) }
        if (p.rows.isEmpty()) item(contentType = "empty", key = "none") { EmptyState(stringResource(R.string.wishes_pool_none), R.drawable.ic_wand_stars) }
        if (statuses.size > 1) item(contentType = "chips", key = "filters") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.Space100), modifier = Modifier.padding(top = Spacing.Space200)) {
                (listOf<Wishes.Status?>(null) + statuses).forEach { s ->
                    FilterChip(shapes = FilterChipDefaults.shapes(), selected = shownFilter == s, onClick = { filter = s },
                        label = { ChipLabel(stringResource(s?.label() ?: R.string.filter_all)) }, leadingIcon = filterCheck(shownFilter == s))
                }
            }
        }
        group(null, shown.size, key = { shown[it].id }, id = "wishes") { i, shapes -> Row(shown[i], shapes) }
    }
    val row = reporting
    if (row != null) ReportDialog(title = stringResource(R.string.wish_report), reasons = REVIEW_REASONS, draft = draft, onDismiss = {
        reporting = null
        draft = null
    }) { reason, note ->
        reporting = null
        scope.launch {
            withContext(Dispatchers.IO) { runCatching { Wishes.report(ctx, source, library, row, reason, note) } }.onSuccess {
                draft = null
                pool = it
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

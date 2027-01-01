// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package moe.shiomi.hometint.app.ui

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearWavyProgressIndicator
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
import androidx.core.graphics.scale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.shiomi.hometint.BuildConfig
import moe.shiomi.hometint.R
import moe.shiomi.hometint.app.CommunityFeature
import moe.shiomi.hometint.app.data.Community
import moe.shiomi.hometint.app.data.Covers
import moe.shiomi.hometint.app.data.Libraries
import moe.shiomi.hometint.app.data.LibraryRef
import moe.shiomi.hometint.app.data.Store
import moe.shiomi.hometint.app.data.UiTasks
import moe.shiomi.hometint.app.data.WorkJob
import moe.shiomi.hometint.format.Safe
import moe.shiomi.hometint.format.Versions

/**
 * Uploading one library to a community source: published as soon as the server's checks pass, or kept for the user
 * alone for a few days. Everything others see of it can be changed here first (name, description, author, licence,
 * version, cover); uploading again replaces the earlier upload.
 */
class UploadActivity : ComposeActivity() {
    @Composable
    override fun Content() = CommunityFeature.Page(this) { UploadScreen(ActivityNav(this), intent.getStringExtra(EXTRA_LIBRARY)) }

    companion object {
        const val EXTRA_LIBRARY = "library"
    }
}

@Composable
internal fun UploadScreen(nav: Nav, libraryId: String?) {
    val ctx = LocalContext.current
    val resources = LocalResources.current
    val locale = LocalConfiguration.current.locales[0]
    val tick = Store.tick.intValue
    val lib = remember(tick, libraryId) { Store.config.libraries.firstOrNull { it.id == libraryId } }
    if (lib == null) {
        LaunchedEffect(Unit) { nav.back?.invoke() }
        return
    }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var reload by remember { mutableIntStateOf(0) }
    // (Read again whenever the page comes back: its ways to support may have been changed on their page.)
    val resumed = LocalResumeCount.current
    val sources = remember(reload, resumed) { Community.sources(ctx) }
    val source = remember(reload, resumed) { Community.current(ctx) }
    val signOut = rememberSignOut(source) { reload++ }
    val login = remember(reload, resumed, source) { source?.let { Community.login(ctx, it) } }.takeIf { !signOut.pending }
    // Why the user's own list couldn't be had, when it couldn't.
    var meFailed by remember { mutableStateOf<Throwable?>(null) }
    val me by produceState<Community.Me?>(null, reload, resumed, source, login) {
        if (source == null || login == null || !value?.login.equals(login, ignoreCase = true)) value = null
        meFailed = null
        if (source != null && login != null) {
            val r = withContext(Dispatchers.IO) { runCatching { Community.me(ctx, source) } }
            meFailed = r.exceptionOrNull()
            value = r.getOrNull() ?: value
        }
    }
    val privateDays = me?.privateDays ?: Community.PRIVATE_DAYS
    // The upload this library becomes again: the one it was uploaded as, or the user's own one it was installed from.
    // (One no longer there is uploaded anew.)
    val remembered = remember(reload, source, lib.id) { source?.let { Community.uploaded(ctx, lib.id, it) } }
    val online = me?.libraries?.let { mine -> mine.firstOrNull { it.id == remembered } ?: mine.firstOrNull { it.id == lib.community } }
    val replace = online?.id ?: remembered.takeIf { me == null }
    // Uploaded before, but who sees that upload isn't known yet: nothing is sent until it is (one for the user alone
    // would become public).
    val unknown = login != null && me == null && (remembered != null || lib.community != null)
    val unknownWhy = meFailed.takeIf { unknown }
    var dialog by rememberSaveable { mutableStateOf<String?>(null) }
    // A source being added that HomeTint doesn't run: asked about first.
    var pendingSource by rememberSaveable { mutableStateOf<String?>(null) }
    // The upload of this library, one at a time, outside the page (UiTasks): turning the phone or leaving the page
    // doesn't stop it, and its outcome waits in the message held for this page until it was seen.
    val job = "upload:" + lib.id
    val held = heldKey(job)
    HeldMessages(held, snackbar)
    OpenHeld(held) { }
    val running = UiTasks.running[job]
    val stage = running?.let { Community.UploadStage.entries.getOrNull(it.step) }
    val progress = running?.fraction?.coerceAtLeast(0f) ?: 0f
    val busy = running != null
    // (Finished while the page looks on: what the server has now is read again.)
    var sawBusy by remember { mutableStateOf(false) }
    LaunchedEffect(busy) {
        if (busy) sawBusy = true
        else if (sawBusy) {
            sawBusy = false
            reload++
        }
    }
    // Who sees it: as the earlier upload, unless chosen here.
    var privateChoice by rememberSaveable { mutableStateOf<Boolean?>(null) }
    val private = privateChoice ?: online?.private ?: false
    // A new version says so (those who have the library are told of it only by a higher version): at least the
    // one after the upload's.
    val serverVersion = online?.version.orEmpty()
    val raised = online != null && serverVersion.isNotEmpty() && (lib.version.isEmpty() || (Versions.compare(lib.version, serverVersion) ?: 0) <= 0)
    val version = if (raised) Versions.next(serverVersion) else lib.version

    fun message(text: String) = scope.launch {
        snackbar.currentSnackbarData?.dismiss()
        snackbar.showSnackbar(text, withDismissAction = true, duration = SnackbarDuration.Long)
    }
    fun failed(e: Throwable) {
        if (e is Community.ApiException && e.code == "signed_out") reload++
        message(communityError(resources, e))
    }
    val signIn = rememberSignIn(source, onError = ::failed) { reload++ }
    fun update(change: (LibraryRef) -> LibraryRef) = Store.update { c -> c.copy(libraries = c.libraries.map { if (it.id == lib.id) change(it) else it }) }

    // The cover: a picture the user picks, made a square PNG of our own (as a cover read from a zip).
    val pickCover = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch {
            val id = withContext(Dispatchers.IO) {
                runCatching {
                    val bytes = ctx.contentResolver.openInputStream(uri)?.use { moe.shiomi.hometint.format.LibraryZip.readLimited(it, 32 shl 20) }
                    bytes?.let(Libraries::normalizeColor)?.let(Store::saveColor)
                }.getOrNull()
            }
            if (id == null) message(resources.getString(R.string.support_image_failed)) else update { it.copy(cover = id) }
        }
    }

    fun upload() {
        val s = source ?: return
        if (busy || unknown) return
        if (version != lib.version) update { it.copy(version = version) }
        // (A library made before ids gets one: later versions, here and on other phones, are known by it.)
        if (lib.libId == null) update { it.copy(libId = Libraries.newLibId()) }
        val title = lib.title(locale)
        val current = Store.config.libraries.firstOrNull { it.id == lib.id } ?: lib
        val app = ctx.applicationContext
        val into = held
        // (Not known yet who sees the library this is a new version of: not said, and the server leaves it as it is.)
        val asPrivate = privateChoice ?: online?.private ?: if (replace == null) false else null
        val maxSize = me?.maxSize ?: 0
        UiTasks.start(job, { report ->
            // (Goes on when HomeTint is left. Whole percents: the bar doesn't need more, and the page isn't drawn again for less.)
            WorkJob.during(app) {
                Community.upload(app, s, current, replace, asPrivate, maxSize) { st, p -> report(UiTasks.Progress(st.ordinal, (p * 100).toInt() / 100f)) }
            }
        }) { r ->
            // (It has icons that were wished for, or others for an app with feedback: the author says what they settle.)
            r.getOrNull()?.let {
                if (it.toConfirm > 0) UiTasks.opens[into] = WishPoolActivity.intent(app, it.id)
                else if (it.toFix > 0) UiTasks.opens[into] = FeedbackInboxActivity.intent(app, it.id)
            }
            UiTasks.say(into, UiTasks.Message({ res ->
                r.fold(
                    { e ->
                        if (e.private) res.getString(R.string.uploaded_private, title,
                            java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM).format(java.util.Date(e.expires)))
                        else res.getString(R.string.uploaded, title)
                    },
                    { e -> communityError(res, e) },
                )
            }, dismissible = true))
        }
    }

    val px = with(LocalDensity.current) { Spacing.Space700.roundToPx() }
    val libraryHeader = stringResource(R.string.libraries)
    val settingsHeader = stringResource(R.string.upload_settings)
    val infoHeader = stringResource(R.string.upload_info)
    Page(title = stringResource(R.string.upload_title), onBack = nav.back, snackbar = snackbar) {
        group(libraryHeader, 1, id = "library") { _, shapes ->
            SegmentedListItem(
                verticalAlignment = listItemAlignment(),
                shapes = shapes,
                colors = segmentedColors(),
                leadingContent = {
                    // Its cover as others will see it: the chosen picture, else one made of its icons.
                    val cover = lib.cover
                    if (cover != null) PreviewImage("color:$cover:$px", Spacing.Space700) { Store.color(cover)?.scale(px, px) }
                    else PreviewImage("auto:${lib.id}:$px:${lib.count}:${lib.color}", Spacing.Space700) { Covers.forLibrary(ctx, lib, px) }
                },
                supportingContent = {
                    // What it holds, as one phrase.
                    val held = buildList {
                        if (lib.count > 0 || lib.color == 0) add(pluralStringResource(R.plurals.mono_count, lib.count, lib.count))
                        if (lib.color > 0) add(pluralStringResource(R.plurals.color_count, lib.color, lib.color))
                    }
                    Text(listPhrase(held))
                },
                trailingContent = trailing(lib.version.ifEmpty { null }?.let { stringResource(R.string.version_value, it) }),
            ) { Text(lib.title(locale)) }
        }
        // Where it goes, as whom, who sees it, and how people can support the user (shown with all their libraries).
        val settings = buildList {
            add("source"); add("account")
            if (login != null) { add("visibility"); add("support") }
        }
        group(settingsHeader, settings.size, key = { settings[it] }, id = "settings") { i, shapes ->
            val key = settings[i]
            val waiting = (key == "account" && signIn.waiting) || (key == "visibility" && unknown && unknownWhy == null)
            val (title, value, error) = when (key) {
                "source" -> Triple(R.string.community_source, source?.removePrefix("https://")?.removeSuffix("/") ?: stringResource(R.string.community_no_source), source == null)
                "account" -> Triple(
                    R.string.community_account,
                    when {
                        signIn.waiting -> stringResource(R.string.community_signing_in)
                        login != null -> stringResource(R.string.community_signed_in_as, login)
                        else -> stringResource(R.string.community_sign_in)
                    },
                    login == null && !signIn.waiting,
                )
                "visibility" -> Triple(
                    R.string.upload_visibility,
                    if (unknown) (if (unknownWhy == null) stringResource(R.string.loading) else communityError(resources, unknownWhy))
                    else if (private) stringResource(R.string.value_detail, stringResource(R.string.upload_private), pluralStringResource(R.plurals.upload_private_summary, privateDays, privateDays))
                    else stringResource(R.string.upload_public),
                    unknownWhy != null,
                )
                else -> Triple(R.string.community_support, listPhrase(me?.support.orEmpty().map { supportName(it) }).ifEmpty { stringResource(R.string.not_set) }, false)
            }
            SegmentedListItem(
                verticalAlignment = listItemAlignment(),
                onClick = {
                    when (key) {
                        "source" -> dialog = if (sources.isEmpty()) "add" else "sources"
                        "account" -> if (login == null) signIn.start() else dialog = "account"
                        // (Not known: asked for again.)
                        "visibility" -> if (unknown) reload++ else dialog = "visibility"
                        else -> ctx.startActivity(Intent(ctx, CommunitySupportActivity::class.java))
                    }
                },
                enabled = !busy && !(if (key == "account") signIn.busy else waiting),
                shapes = shapes,
                colors = segmentedColors(),
                supportingContent = { Text(value, color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant) },
                trailingContent = {
                    if (waiting) LoadingIndicator(Modifier.size(Spacing.Space300))
                    else if (key == "visibility" && unknown) TextButton(shapes = ButtonDefaults.shapes(), onClick = { reload++ }) { Text(stringResource(R.string.retry)) }
                },
            ) { Text(stringResource(title)) }
        }
        // What others see of it (written into the library here as well).
        group(infoHeader, 6, id = "info") { i, shapes ->
            if (i == 5) {
                val removeText = stringResource(R.string.remove)
                SegmentedListItem(
                    verticalAlignment = listItemAlignment(),
                    onClick = { openOrToast(ctx) { pickCover.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) } },
                    enabled = !busy,
                    shapes = shapes,
                    colors = segmentedColors(),
                    supportingContent = { Text(stringResource(if (lib.cover != null) R.string.cover_picked else R.string.cover_auto)) },
                    trailingContent = {
                        val cover = lib.cover
                        if (cover != null) TooltipIconButton(R.drawable.ic_delete, removeText, enabled = !busy) {
                            // (The picture is kept a while for Undo: nothing refers to it any more.)
                            Store.keepFilesForUndo()
                            update { it.copy(cover = null) }
                            val id = lib.id
                            UiTasks.say(held, UiTasks.Message({ it.getString(R.string.cover_removed) }, action = R.string.undo, act = {
                                Store.keepFilesForUndo()
                                Store.update { c -> c.copy(libraries = c.libraries.map { l -> if (l.id == id && l.cover == null) l.copy(cover = cover) else l }) }
                            }))
                        }
                    },
                ) { Text(stringResource(R.string.cover)) }
                return@group
            }
            val (title, value, error) = when (i) {
                0 -> Triple(R.string.library_name, lib.title(locale), false)
                1 -> Triple(R.string.library_description, lib.about(locale).ifEmpty { stringResource(R.string.not_set) }, false)
                2 -> Triple(R.string.library_author, lib.author.ifEmpty { stringResource(R.string.not_set) }, false)
                3 -> Triple(R.string.library_license, lib.license.ifEmpty { stringResource(R.string.required) }, lib.license.isEmpty())
                else -> Triple(
                    R.string.library_version,
                    if (raised) "$serverVersion → $version" else version.ifEmpty { stringResource(R.string.not_set) },
                    false,
                )
            }
            SegmentedListItem(
                verticalAlignment = listItemAlignment(),
                onClick = { dialog = listOf("name", "description", "author", "license", "version")[i] },
                enabled = !busy,
                shapes = shapes,
                colors = segmentedColors(),
                supportingContent = {
                    Text(value, color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 3, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                },
            ) { Text(stringResource(title)) }
        }
        item(contentType = "upload") {
            Column(Modifier.fillMaxWidth().padding(top = Spacing.Space300), verticalArrangement = Arrangement.spacedBy(Spacing.Space200)) {
                // (What a public library goes through; one for the user alone is not shown to anyone.)
                if (!private) Text(stringResource(R.string.upload_rules), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = Spacing.Space200))
                val st = stage
                if (st != null) {
                    // Each step as far as it can be measured: the zip (its pictures), sending (bytes that have left
                    // the phone), then the server's checks (no measure: indeterminate).
                    val label = stringResource(when (st) {
                        Community.UploadStage.PREPARING -> R.string.upload_preparing
                        Community.UploadStage.SENDING -> R.string.uploading
                        Community.UploadStage.CHECKING -> R.string.upload_checking
                    })
                    Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
                    val bar = Modifier.fillMaxWidth().semantics {
                        contentDescription = label
                        liveRegion = LiveRegionMode.Polite
                    }
                    if (st == Community.UploadStage.CHECKING) LinearWavyProgressIndicator(modifier = bar)
                    else LinearWavyProgressIndicator(progress = { progress }, modifier = bar)
                }
                Button(
                    shapes = ButtonDefaults.shapes(),
                    enabled = !busy && !unknown && source != null && login != null && lib.license.isNotEmpty(),
                    onClick = { upload() },
                    // (Full width on phones only: m3 Buttons keep from long, flat ones in larger windows.)
                    modifier = if (windowWidthDp() < MEDIUM_WIDTH) Modifier.fillMaxWidth() else Modifier.align(Alignment.End),
                ) {
                    Icon(painterResource(R.drawable.ic_backup), contentDescription = null, modifier = Modifier.size(ButtonDefaults.iconSizeFor(ButtonDefaults.MinHeight)))
                    Spacer(Modifier.size(ButtonDefaults.IconSpacing))
                    Text(stringResource(if (replace != null) R.string.upload_update else R.string.upload))
                }
            }
        }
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
            // (A source HomeTint doesn't run: asked about first, as on the community page.)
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
        "account" -> AlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text(stringResource(R.string.community_account)) },
            text = { Text(stringResource(R.string.community_signed_in_as, login.orEmpty())) },
            confirmButton = {
                TextButton(shapes = ButtonDefaults.shapes(), onClick = {
                    dialog = null
                    signOut.start()
                }) { Text(stringResource(R.string.community_sign_out)) }
            },
            dismissButton = { TextButton(shapes = ButtonDefaults.shapes(), onClick = { dialog = null }) { Text(stringResource(R.string.close)) } },
        )
        "visibility" -> {
            val publicSummary = stringResource(R.string.upload_public_summary)
            val privateSummary = pluralStringResource(R.plurals.upload_private_summary, privateDays, privateDays)
            ChoiceDialog(
                title = stringResource(R.string.upload_visibility),
                options = listOf(false to stringResource(R.string.upload_public), true to stringResource(R.string.upload_private)),
                selected = private,
                confirm = stringResource(R.string.select),
                onDismiss = { dialog = null },
                supporting = { if (it) privateSummary else publicSummary },
            ) {
                privateChoice = it
                dialog = null
            }
        }
        "name" -> TextInputDialog(
            title = stringResource(R.string.library_name), initial = lib.title(locale), confirm = stringResource(R.string.save),
            check = { cleanLine(it, LibraryRef.NAME_MAX) }, onDismiss = { dialog = null },
        ) { text ->
            // (As renaming on the libraries page: the given name wins over the author's translations of the old one.)
            if (text != lib.title(locale)) update {
                it.copy(name = text, renamed = true, translations = it.translations.mapValues { (_, t) -> t.copy(name = null) }.filterValues { t -> t.description != null })
            }
            dialog = null
        }
        "description" -> TextInputDialog(
            title = stringResource(R.string.library_description), initial = lib.about(locale), confirm = stringResource(R.string.save), multiline = true,
            check = { Safe.text(it, LibraryRef.DESCRIPTION_MAX, multiline = true) }, onDismiss = { dialog = null },
        ) { text ->
            if (text != lib.about(locale)) update {
                it.copy(description = text, translations = it.translations.mapValues { (_, t) -> t.copy(description = null) }.filterValues { t -> t.name != null })
            }
            dialog = null
        }
        "author" -> TextInputDialog(
            title = stringResource(R.string.library_author), initial = lib.author, confirm = stringResource(R.string.save),
            check = { Safe.text(it, LibraryRef.AUTHOR_MAX) }, onDismiss = { dialog = null },
        ) { text ->
            update { it.copy(author = text) }
            dialog = null
        }
        "license" -> LicenseDialog(lib.license, onDismiss = { dialog = null }) { choice ->
            update { it.copy(license = choice) }
            dialog = null
        }
        "version" -> TextInputDialog(
            title = stringResource(R.string.library_version), initial = version, confirm = stringResource(R.string.save),
            invalid = if (serverVersion.isNotEmpty()) stringResource(R.string.upload_version_higher, serverVersion) else null,
            check = { t ->
                Safe.text(t, LibraryRef.VERSION_MAX).takeIf { v ->
                    v.isNotEmpty() && (online == null || serverVersion.isEmpty() || (Versions.compare(v, serverVersion) ?: 0) > 0)
                }
            },
            onDismiss = { dialog = null },
        ) { text ->
            update { it.copy(version = text) }
            dialog = null
        }
    }
}

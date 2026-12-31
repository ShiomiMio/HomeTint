// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package moe.shiomi.hometint.app.ui

import android.content.Context
import android.net.Uri
import android.system.ErrnoException
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.WorkerThread
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.SmallExtendedFloatingActionButton
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TriStateCheckbox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.core.content.edit
import java.io.File
import java.io.FileNotFoundException
import java.text.NumberFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import moe.shiomi.hometint.R
import moe.shiomi.hometint.app.Launchers
import moe.shiomi.hometint.app.data.AppEntry
import moe.shiomi.hometint.app.data.Apps
import moe.shiomi.hometint.app.data.ColorShape
import moe.shiomi.hometint.app.data.Convert
import moe.shiomi.hometint.app.data.Drafts
import moe.shiomi.hometint.app.data.IconPacks
import moe.shiomi.hometint.app.data.LibSource
import moe.shiomi.hometint.app.data.Libraries
import moe.shiomi.hometint.app.data.LibraryMaker
import moe.shiomi.hometint.app.data.LibraryRef
import moe.shiomi.hometint.app.data.Previews
import moe.shiomi.hometint.app.data.Sources
import moe.shiomi.hometint.app.data.Store
import moe.shiomi.hometint.app.data.UiTasks
import moe.shiomi.hometint.core.Resolver
import moe.shiomi.hometint.core.Rules
import moe.shiomi.hometint.format.Safe
import moe.shiomi.hometint.format.Versions
import moe.shiomi.hometint.format.bestEffort

/**
 * A new icon library to share, or a new version of one made here: its info (name, author, description, version, and
 * under "advanced" licence, homepage and the suggested colour-icon shape), where its icons come from (the apps' current
 * icons, or an icon pack, installed or in an APK file, whose own name, author and the like are read in), what it holds and the apps. It is
 * built in the background like an install, and the library page offers to share it. Converting an icon pack says whose
 * icons they are; a monochrome pack's glyphs (Lawnicons, Arcticons…) become Monet icons as they are.
 */
class CreateLibraryActivity : ComposeActivity() {
    @Composable
    override fun Content() = CreateLibraryScreen(
        ActivityNav(this), intent.getBooleanExtra(EXTRA_FROM_PACK, false), intent.getStringExtra(EXTRA_UPDATE),
        intent.getStringExtra(EXTRA_PACK), packFile = intent.data,
    ) { finish() }

    companion object {
        /** Start with an icon pack as the source (the library page's "Convert icon pack"). */
        const val EXTRA_FROM_PACK = "from_pack"

        /** The library (id) to make a new version of: its info and choices filled in, its version raised. */
        const val EXTRA_UPDATE = "update"

        /**
         * An installed pack to move over (the library page's "From other apps"): chosen as the source, its details
         * filled in, and for a monochrome pack every icon it has, so creating is the only step left.
         */
        const val EXTRA_PACK = "pack"

        /** The intent's data instead: an icon pack's APK file (the library page's Import), opened as the source. */
    }
}

/** Where a new library's icons come from. */
private enum class IconSource { CURRENT, PACK }

private class Candidate(val entry: AppEntry, val source: Resolver.Source)

private class Candidates(val custom: List<Candidate>, val other: List<Candidate>, val rules: Rules, val revision: Long)

/**
 * The apps on this phone an icon pack has an icon for, the pack's icons by package (read once), and how many icons
 * "every icon" brings ([whole]); the other apps ([masked]) when the pack draws such apps ([fallback]: its back plate,
 * mask…), for colour icons.
 */
private class PackCandidates(
    val pack: String,
    val index: IconPacks.Index,
    val apps: List<AppEntry>,
    val masked: List<AppEntry>,
    val fallback: IconPacks.Fallback?,
    val whole: Int,
    /** Its themed-icon map by package (the first entry for a package counts, as the conversion takes it). */
    val themed: Map<String, IconPacks.Themed>,
)

/** Every app; the ones set one by one apart. (Colour icons exist for every app, Monet icons for most.) */
@WorkerThread
private fun loadCandidates(ctx: Context): Candidates {
    val rules = Store.previewRules()
    val revision = Store.revision
    val c = Store.config
    val custom = ArrayList<Candidate>()
    val other = ArrayList<Candidate>()
    Apps.load(ctx).forEach { e ->
        val source = Sources.of(ctx, e, rules)
        if (Apps.ruleFor(c, e).second != null) custom += Candidate(e, source) else other += Candidate(e, source)
    }
    return Candidates(custom, other, rules, revision)
}

@WorkerThread
private fun loadPackCandidates(ctx: Context, pack: String): PackCandidates {
    val contents = runCatching { IconPacks.contents(ctx, pack) }.getOrNull()
    val items = contents?.items.orEmpty()
    val index = IconPacks.Index(items)
    val (apps, rest) = Apps.load(ctx).partition { e -> index.item(e.pkg, e.component.className) != null }
    val fallback = contents?.fallback
    val themed = IconPacks.themed(ctx, pack)
    val packageGlyphs = themed.filter { it.component == null }.reversed().associateBy { it.pkg }
    val whole = LibraryMaker.wholeTargets(items, packageGlyphs).size
    return PackCandidates(pack, index, apps, if (fallback != null) rest else emptyList(), fallback, whole, IconPacks.themedByTarget(themed))
}

/**
 * What still has to be put right before a library can be made, if anything: what the create button says, and the item of
 * the page it goes to. [pack]: whether one is chosen, and [gone]: it can't be read (it was uninstalled). [offered] and
 * [chosen]: how many apps are listed and ticked, which doesn't matter when every icon of the pack is taken ([whole]).
 */
internal fun missingForLibrary(
    name: String, homepageOk: Boolean, fromPack: Boolean, pack: Boolean, gone: Boolean, whole: Boolean, offered: Int, chosen: Int,
): Pair<Int, String>? = when {
    name.isEmpty() -> R.string.name_required to "name"
    !homepageOk -> R.string.homepage_invalid to "advanced:group"
    fromPack && !pack -> R.string.choose_pack to "g:source:1"
    fromPack && gone -> R.string.pack_missing to "g:source:1"
    fromPack && whole -> null
    // (No app to choose: what the library is made of has to change.)
    offered == 0 -> (if (fromPack) R.string.no_pack_apps else R.string.no_glyph_apps) to "g:source:0"
    chosen == 0 -> R.string.pick_app to "g:all:0"
    else -> null
}

private fun authorPrefs(ctx: Context) = ctx.getSharedPreferences("ui", Context.MODE_PRIVATE)

/** One pack file is opened at a time: opening one ends by deleting the cache's other copies, one still being written too. */
private val opening = Mutex()

@Composable
internal fun CreateLibraryScreen(nav: Nav, fromPack: Boolean, updateId: String?, migrate: String? = null, packFile: Uri? = null, done: () -> Unit) {
    val ctx = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val tick = Store.tick.intValue
    val oplus = remember { Launchers.isOplus(ctx) }
    // A new version of a library made here: its info and how it was made, as the starting point.
    val updating = remember(updateId) { updateId?.let { id -> Store.config.libraries.firstOrNull { it.id == id } } }
    val made = updating?.source
    var source by rememberSaveable {
        mutableStateOf(if (fromPack || migrate != null || made?.kind == LibSource.PACK) IconSource.PACK else IconSource.CURRENT)
    }
    var pack by rememberSaveable { mutableStateOf(made?.pack ?: migrate) }
    // An icon pack opened from an APK file: its copy in the cache (opened again after the app was restarted), and a count
    // that has a pack's details read again when a file of the same pack is opened anew.
    var openedFile by rememberSaveable { mutableStateOf<String?>(null) }
    var packRev by rememberSaveable { mutableIntStateOf(0) }
    // The file being opened, until it is (or couldn't be): the page made anew meanwhile, as by a rotation, opens it again.
    var openingFile by rememberSaveable { mutableStateOf(packFile) }
    val packKey = pack?.let { "$it/$packRev" }
    var choosingPack by rememberSaveable { mutableStateOf(false) }
    // Opened from "Convert icon pack": the pack choice comes up once by itself.
    var packAsked by rememberSaveable { mutableStateOf(false) }
    // A pack just chosen whose details (name, author…) are still to be filled in once they are read.
    var fillFrom by rememberSaveable { mutableStateOf(if (updateId == null) migrate else null) }
    val packs by produceState<List<IconPacks.Pack>?>(null) {
        value = withContext(Dispatchers.IO) { runCatching { IconPacks.list(ctx) }.getOrDefault(emptyList()) }
    }
    val current by produceState<Candidates?>(null, tick, localeKey()) { value = withContext(Dispatchers.IO) { loadCandidates(ctx) } }
    fun reopen() = openedFile?.let { IconPacks.open(ctx, File(it)) }
    val packData by produceState<PackCandidates?>(null, packKey) {
        value = pack?.let { p -> withContext(Dispatchers.IO) { reopen(); loadPackCandidates(ctx, p) } }
    }
    // (Kept with the pack it was read for: the previous pack's stays until the new one's is read.)
    val packMeta by produceState<Pair<String, IconPacks.Meta?>?>(null, packKey) {
        val key = packKey
        value = pack?.let { p -> key?.let { k -> k to withContext(Dispatchers.IO) { reopen(); IconPacks.meta(ctx, p) } } }
    }
    // Picked apps (activity targets) for each source, kept across rotation; null until a first choice is made for it.
    var pickedCurrent by rememberSaveable { mutableStateOf<List<String>?>(null) }
    var pickedPack by rememberSaveable { mutableStateOf<List<String>?>(null) }
    val madeContent = made?.let { LibraryMaker.Content.of(it.mono, it.color) }
        ?: updating?.let { LibraryMaker.Content.of(it.count > 0, it.color > 0) }
    var contentCurrent by rememberSaveable { mutableStateOf(madeContent?.takeIf { made?.kind != LibSource.PACK } ?: LibraryMaker.Content.MONO) }
    var contentPack by rememberSaveable { mutableStateOf(madeContent?.takeIf { made?.kind == LibSource.PACK } ?: LibraryMaker.Content.COLOR) }
    // Every icon of the pack (what it has beyond icons for apps too), or only this phone's apps.
    var whole by rememberSaveable { mutableStateOf(made?.whole == true || (updateId == null && migrate != null)) }
    // The info of a new library (name, author, description, version, licence, homepage): the author and licence given last time.
    val ownInfo = listOf(stringResource(R.string.default_library_name), authorPrefs(ctx).getString("author", "").orEmpty(), "", "1.0",
        authorPrefs(ctx).getString("license", "").orEmpty(), "")
    // What the page itself filled in last: what differs from it now was typed or chosen here, and stays when another source
    // fills in its own.
    var filled by rememberSaveable {
        mutableStateOf(updating?.let { listOf(it.name, it.author, it.description, Versions.next(it.version), it.license, it.homepage.orEmpty()) } ?: ownInfo)
    }
    val firstShape = rememberSaveable { updating?.shape ?: ColorShape.KEEP }
    // What was typed here before and the page left: there again, unless the library has changed since. Its info only: what it
    // is made of is read from this phone each time. (None on a page opened for a pack: that shows what the pack says.)
    val draftKey = Drafts.libraryKey(updating?.id).takeIf { !fromPack && migrate == null && packFile == null && (updateId == null || updating != null) }
    val state = rememberSaveable { Drafts.stateOf(updating) }
    val held = heldFormKey("library_edit")
    val first = rememberDraft(held) { draftKey?.let { Drafts.library(ctx, it, filled + firstShape.id, state) } } ?: (filled + firstShape.id)
    val name = rememberTextFieldState(first[0])
    val author = rememberTextFieldState(first[1])
    val description = rememberTextFieldState(first[2])
    val version = rememberTextFieldState(first[3])
    var license by rememberSaveable { mutableStateOf(first[4]) }
    var choosingLicense by rememberSaveable { mutableStateOf(false) }
    val homepage = rememberTextFieldState(first[5])
    var shape by rememberSaveable { mutableStateOf(ColorShape.of(first[6])) }
    // ([all]: over what was typed here too.)
    fun fillIn(info: List<String>, all: Boolean = false) {
        listOf(name, author, description, version, null, homepage).forEachIndexed { i, field ->
            if (field == null) { if (all || license == filled[i]) license = info[i] }
            else if (all || field.text.toString() == filled[i]) field.setTextAndPlaceCursorAtEnd(info[i])
        }
        filled = info
    }
    fun typed() = Drafts.changed(filled + firstShape.id,
        listOf(name, author, description, version).map { it.text.toString() } + license + homepage.text.toString() + shape.id)
    val keep = rememberDraftKeeper(draftKey, state, ::typed)
    HeldMessages(held, snackbar) { m ->
        if (m.tag != TAG_DRAFT) return@HeldMessages
        fillIn(filled, all = true)
        shape = firstShape
    }
    var advanced by rememberSaveable { mutableStateOf(false) }
    val locale = LocalConfiguration.current.locales[0]
    val packLabel = IconPacks.opened(pack)?.name ?: packs?.firstOrNull { it.pkg == pack }?.label
    val cur = current
    val pd = packData?.takeIf { it.pack == pack }
    val metaRead = pack != null && packMeta?.first == packKey
    val meta = packMeta?.takeIf { metaRead }?.second
    // A monochrome pack's glyphs are taken as they are for Monet icons (as the create button passes it on); HomeTint's
    // own packs hold its masks as they are (LibraryMaker.createFromPack).
    val direct = meta?.mono == true && !meta.hometint

    fun say(text: Int) = scope.launch {
        snackbar.currentSnackbarData?.dismiss()
        snackbar.showSnackbar(resources.getString(text), withDismissAction = true)
    }
    // The file opened before isn't read any more once another pack is the source, unless a library is being made.
    fun closeFile() {
        val f = openedFile ?: return
        if (!Libraries.Task.running) IconPacks.opened(pack)?.takeIf { it.file.path == f }?.let(IconPacks::close)
    }
    // An icon pack's APK file as the source: opened (copied into the cache, nothing installed); a new version of a library
    // takes only a file of the same pack.
    LaunchedEffect(openingFile) {
        val uri = openingFile ?: return@LaunchedEffect
        val r = withContext(Dispatchers.IO) {
            opening.withLock {
                // (The page closed meanwhile takes nothing: the pack is read as installed, not from a file nobody chose.)
                runCatching { IconPacks.open(ctx, uri) }.also { if (!isActive) it.getOrNull()?.let(IconPacks::close) }
            }
        }
        openingFile = null
        val a = r.getOrElse { e ->
            // (A file that can't be read, or copied for want of room, may well be an icon pack.)
            val unread = e is SecurityException || e is FileNotFoundException || e.cause is ErrnoException
            say(if (e is Libraries.TooLargeException) R.string.convert_too_large else if (unread) R.string.file_unreadable else R.string.convert_not_pack)
            return@LaunchedEffect
        }
        if (updating != null && a.pkg != made?.pack) {
            // (Not taken: its package is read as installed again.)
            IconPacks.close(a)
            say(R.string.pack_file_other)
            return@LaunchedEffect
        }
        closeFile()
        source = IconSource.PACK
        openedFile = a.file.path
        packRev++
        pickedPack = null
        if (updating == null) fillFrom = a.pkg
        pack = a.pkg
    }
    val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) openingFile = uri }
    fun choosePackFile() {
        bestEffort { pickFile.launch(arrayOf(Convert.APK_TYPE, "application/octet-stream")) }
    }
    // The file is let go when the page is closed (not when it is only remade, as on rotation or after the system took it
    // away in the background), once a library being made from it is done.
    val activity = LocalActivity.current
    val leftFile by rememberUpdatedState(openedFile)
    val leftPack by rememberUpdatedState(pack)
    DisposableEffect(Unit) {
        onDispose {
            val a = IconPacks.opened(leftPack)?.takeIf { it.file.path == leftFile } ?: return@onDispose
            if (activity?.isFinishing != true) return@onDispose
            UiTasks.scope.launch {
                snapshotFlow { Libraries.Task.running }.first { !it }
                IconPacks.close(a)
            }
        }
    }
    LaunchedEffect(packs) {
        val list = packs ?: return@LaunchedEffect
        if (fromPack && !packAsked && pack == null && packFile == null) {
            packAsked = true
            // (No pack installed: an APK file is the only choice.)
            if (list.isEmpty()) choosePackFile() else choosingPack = true
        }
    }
    // The apps to start with: those set one by one, or for a new version the apps the library covers.
    val covered by produceState<Set<String>?>(if (updating == null) emptySet() else null, updateId) {
        if (updating != null) value = withContext(Dispatchers.IO) { Store.libraryIcons(updating.id).mapNotNullTo(HashSet()) { it.target } }
    }
    fun coveredTarget(e: AppEntry) = covered.orEmpty().let { e.activityTarget in it || e.pkg in it }
    LaunchedEffect(cur, covered) {
        if (cur != null && covered != null && pickedCurrent == null) {
            pickedCurrent = if (updating != null) (cur.custom + cur.other).filter { coveredTarget(it.entry) }.map { it.entry.activityTarget }
            else cur.custom.map { it.entry.activityTarget }
        }
    }
    LaunchedEffect(pd, covered) {
        if (pd != null && covered != null && pickedPack == null) {
            pickedPack = (pd.apps + pd.masked).filter { updating == null || made?.pack != pd.pack || coveredTarget(it) }.map { it.activityTarget }
        }
    }
    // A new version of a converted pack takes the pack's own version (the pack may have been updated since).
    var versionFromPack by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(meta) {
        val m = meta ?: return@LaunchedEffect
        if (updating != null && made?.kind == LibSource.PACK && m.version.isNotEmpty() && !versionFromPack) {
            versionFromPack = true
            fillIn(filled.mapIndexed { i, s -> if (i == 3) m.version else s })
        }
    }
    fun packInfo(m: IconPacks.Meta) = listOf(
        m.name.ifEmpty { packLabel ?: pack.orEmpty() },
        // (A pack that names no author or version: the user's name and the first version, not the previous pack's.)
        m.author.ifEmpty { ownInfo[1] },
        m.description.ifEmpty { resources.getString(R.string.pack_description, m.name) },
        m.version.ifEmpty { "1.0" },
        m.license,
        m.homepage.orEmpty(),
    )
    // A pack just chosen: what it says about itself becomes the library's info (all of it can still be changed).
    LaunchedEffect(meta, fillFrom) {
        val m = meta ?: return@LaunchedEffect
        if (fillFrom != pack) return@LaunchedEffect
        fillFrom = null
        if (source == IconSource.PACK) fillIn(packInfo(m))
        // A monochrome pack is a library of Monet icons.
        contentPack = if (m.mono) LibraryMaker.Content.MONO else LibraryMaker.Content.COLOR
    }

    val content = if (source == IconSource.PACK) contentPack else contentCurrent
    val allIcons = source == IconSource.PACK && whole
    // Current icons: a Monet icon needs a glyph (any source but the ART+ icon); a colour icon every app has.
    val currentApps = cur?.let { it.custom + it.other }.orEmpty().filter { content.color || it.source != Resolver.Source.ORIGINAL }
    // A pack's apps: with colour icons, also those it has no icon for, drawn with its mask (when it has one).
    val packApps = pd?.let { it.apps + if (content.color) it.masked else emptyList() }.orEmpty()
    val shownTargets = if (source == IconSource.PACK) packApps.map { it.activityTarget } else currentApps.map { it.entry.activityTarget }
    // The packages the list below has, and how many icons of the version before a new one keeps beside those chosen of them.
    val offered = remember(cur, content) { currentApps.mapTo(HashSet()) { it.entry.pkg } }
    val keptCount by produceState(0, offered, cur == null, tick) {
        value = if (updating == null || cur == null || made?.kind == LibSource.PACK) 0
        else withContext(Dispatchers.IO) { LibraryMaker.keptIcons(Store.libraryIcons(updating.id), content, offered).size }
    }
    val picked = if (source == IconSource.PACK) pickedPack else pickedCurrent
    val chosen = picked.orEmpty().toSet()
    val chosenShown = shownTargets.count { it in chosen }
    fun setPicked(list: List<String>) = if (source == IconSource.PACK) pickedPack = list else pickedCurrent = list
    val busy = Libraries.Task.running
    val loading = stringResource(R.string.loading)
    val create = stringResource(if (updating != null) R.string.update else R.string.create)
    // (As it is kept: without invisible characters, never cut within one.)
    val nameText = Safe.text(name.text.toString(), LibraryRef.NAME_MAX)
    val homepageText = homepage.text.toString().trim()
    val homepageOk = homepageText.isEmpty() || Safe.https(homepageText) != null
    // The apps, or the pack chosen, still being read (with which of them are ticked): what is missing isn't known yet.
    val reading = if (source == IconSource.CURRENT) cur == null || picked == null
    else openingFile != null || (pack != null && (!metaRead || (meta != null && (pd == null || picked == null))))
    val listState = rememberLazyListState()
    // (Made once: a second press may come before the page is gone.)
    var making by remember { mutableStateOf(false) }

    Page(
        title = stringResource(if (updating != null) R.string.update_library else R.string.new_library),
        onBack = nav.back,
        snackbar = snackbar,
        fabSpace = true,
        listState = listState,
        fab = {
            // One library job at a time (an install may be running). With something missing, it goes there and says it.
            if (!busy) SmallExtendedFloatingActionButton(
                text = { Text(create) },
                icon = { Icon(painterResource(if (updating != null) R.drawable.ic_refresh else R.drawable.ic_library_add), contentDescription = create) },
                onClick = click@{
                    if (making || reading || Libraries.Task.running) return@click
                    val wrong = missingForLibrary(nameText, homepageOk, source == IconSource.PACK, pack != null, metaRead && meta == null, whole,
                        shownTargets.size, chosenShown)
                    if (wrong != null) {
                        val (text, key) = wrong
                        if (key == "advanced:group") advanced = true
                        scope.launch { listState.revealItem(key) }
                        say(text)
                        return@click
                    }
                    making = true
                    val a = Safe.text(author.text.toString(), LibraryRef.AUTHOR_MAX)
                    val about = Safe.text(description.text.toString(), LibraryRef.DESCRIPTION_MAX, multiline = true)
                    // (A pack's author and licence are its author's, not the user's to start from next time.)
                    if (source != IconSource.PACK) authorPrefs(ctx).edit {
                        putString("author", a)
                        putString("license", license)
                    }
                    val info = LibraryMaker.NewLibrary(
                        nameText, a, about,
                        version = Safe.text(version.text.toString(), LibraryRef.VERSION_MAX),
                        license = Safe.text(license, LibraryRef.LICENSE_MAX),
                        homepage = Safe.https(homepageText),
                        shape = if (content.color) shape else ColorShape.KEEP,
                        libId = updating?.libId,
                        // (A pack's own name and description in other languages, while they are the pack's.)
                        translations = if (source == IconSource.PACK && meta != null) LibraryMaker.packTexts(meta, nameText, about, locale) else emptyMap(),
                    )
                    // (What was typed stays kept until the library is there: making it may fail.)
                    keep()
                    val there = draftKey?.let { Drafts.making(ctx, it, typed()) } ?: {}
                    if (source == IconSource.PACK && pd != null) {
                        val options = LibraryMaker.PackOptions(pd.pack, whole = allIcons, direct = direct && content.mono)
                        Libraries.Task.create(ctx, info, content, packApps.filter { it.activityTarget in chosen }, options, replace = updating?.id, made = there)
                    } else {
                        Libraries.Task.create(ctx, info, content, currentApps.filter { it.entry.activityTarget in chosen }.map { it.entry }, replace = updating?.id,
                            offered = offered, made = there)
                    }
                    done()
                },
            )
        },
    ) {
        // The library's info, as the format carries it (docs/LIBRARY_FORMAT.md).
        item(contentType = "field", key = "name") {
            OutlinedTextField(
                state = name,
                label = { Text(stringResource(R.string.library_name)) },
                lineLimits = TextFieldLineLimits.SingleLine,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                isError = nameText.isEmpty(),
                // (Said, not only shown in the error colour: the create button waits for a name.)
                supportingText = if (nameText.isEmpty()) ({ Text(stringResource(R.string.name_required)) }) else null,
                modifier = Modifier.fillMaxWidth().padding(top = Spacing.Space100),
            )
        }
        item(contentType = "field", key = "author") {
            OutlinedTextField(
                state = author,
                label = { Text(stringResource(R.string.library_author)) },
                lineLimits = TextFieldLineLimits.SingleLine,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                modifier = Modifier.fillMaxWidth().padding(top = Spacing.Space100),
            )
        }
        item(contentType = "field", key = "version") {
            OutlinedTextField(
                state = version,
                label = { Text(stringResource(R.string.library_version)) },
                lineLimits = TextFieldLineLimits.SingleLine,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                modifier = Modifier.fillMaxWidth().padding(top = Spacing.Space100),
            )
        }
        item(contentType = "field", key = "description") {
            OutlinedTextField(
                state = description,
                label = { Text(stringResource(R.string.library_description)) },
                lineLimits = TextFieldLineLimits.MultiLine(minHeightInLines = 2, maxHeightInLines = 5),
                modifier = Modifier.fillMaxWidth().padding(top = Spacing.Space100),
            )
        }
        // Less used fields, folded away: licence, homepage, the colour icons' suggested shape (the rest of the format,
        // such as translations and aliases, is for authors writing the info file themselves).
        expandableGroup("advanced", R.string.advanced_options, advanced, { advanced = !advanced }, if (content.color) 3 else 2) { i, shapes ->
            when (i) {
                0 -> SegmentedListItem(
                    verticalAlignment = listItemAlignment(),
                    onClick = { choosingLicense = true },
                    shapes = shapes,
                    colors = segmentedColors(),
                    supportingContent = { Text(license.ifEmpty { stringResource(R.string.not_set) }) },
                ) { Text(stringResource(R.string.library_license)) }
                1 -> TextFieldRow(
                    stringResource(R.string.library_homepage), homepage, shapes, KeyboardType.Uri,
                    error = stringResource(R.string.homepage_invalid),
                ) { it.isEmpty() || Safe.https(it) != null }
                else -> ChoiceRow(
                    stringResource(R.string.color_shape), shapes,
                    listOf(ColorShape.KEEP to stringResource(R.string.shape_keep), ColorShape.SYSTEM to stringResource(R.string.shape_system)),
                    shape,
                ) { shape = it }
            }
        }
        // Where the icons come from (with the pack, when it is one), what the library holds, and from a pack how many
        // of them.
        val packRows = if (source == IconSource.PACK) 4 else 2
        group(null, packRows, id = "source") { i, shapes ->
            when {
                // (A new version is made the way the library was: shown, not chosen.)
                i == 0 && updating != null -> SegmentedListItem(
                    shapes = shapes,
                    colors = segmentedColors(),
                    verticalAlignment = listItemAlignment(),
                    supportingContent = { Text(stringResource(if (source == IconSource.PACK) R.string.source_pack else R.string.source_current)) },
                ) { Text(stringResource(R.string.library_source)) }
                i == 0 -> ChoiceRow(
                    stringResource(R.string.library_source), shapes,
                    listOf(IconSource.CURRENT to stringResource(R.string.source_current), IconSource.PACK to stringResource(R.string.source_pack)),
                    source,
                ) {
                    // (Its own info goes with a source: icons of this phone are the user's library, not the pack's author's.)
                    if (it == IconSource.CURRENT) fillIn(ownInfo) else if (meta != null && fillFrom == null) fillIn(packInfo(meta))
                    source = it
                }
                i == 1 && source == IconSource.PACK -> {
                    val none = packs?.isEmpty() == true
                    // (A new version is made from the same pack: its file can be opened again once the pack is gone.)
                    val missing = updating != null && metaRead && meta == null
                    SegmentedListItem(
                        onClick = { if (none || updating != null) choosePackFile() else choosingPack = true },
                        enabled = packs != null && openingFile == null && (updating == null || missing),
                        shapes = shapes,
                        colors = segmentedColors(),
                        verticalAlignment = listItemAlignment(),
                        supportingContent = {
                            Text(packLabel ?: stringResource(if (missing) R.string.pack_file else if (none) R.string.no_icon_packs else R.string.pack_not_chosen))
                        },
                    ) { Text(stringResource(R.string.source_pack)) }
                }
                i == 2 && source == IconSource.PACK -> ChoiceRow(
                    stringResource(R.string.library_content), shapes,
                    listOf(
                        LibraryMaker.Content.MONO to stringResource(R.string.section_mono),
                        LibraryMaker.Content.COLOR to stringResource(R.string.section_color),
                        LibraryMaker.Content.BOTH to stringResource(R.string.content_both),
                    ),
                    contentPack,
                ) { contentPack = it }
                i == 3 -> ChoiceRow(
                    stringResource(R.string.pack_range), shapes,
                    listOf(
                        false to stringResource(R.string.range_installed),
                        true to (pd?.whole?.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.range_all_count, it, it) } ?: stringResource(R.string.range_all)),
                    ),
                    whole,
                ) { whole = it }
                else -> ChoiceRow(
                    stringResource(R.string.library_content), shapes,
                    listOf(
                        LibraryMaker.Content.MONO to stringResource(R.string.section_mono),
                        LibraryMaker.Content.COLOR to stringResource(R.string.section_color),
                        LibraryMaker.Content.BOTH to stringResource(R.string.content_both),
                    ),
                    contentCurrent,
                ) { contentCurrent = it }
            }
        }
        if (source == IconSource.PACK) {
            // Whose icons they are, before any is taken (shown as long as a pack is the source): for an open-source
            // library its author and licence, otherwise that they belong to the pack's author.
            if ((pack != null && !metaRead) || openingFile != null) {
                item(contentType = "loading") {
                    Box(Modifier.fillMaxWidth().padding(top = Spacing.Space700), contentAlignment = Alignment.Center) {
                        LoadingIndicator(Modifier.semantics { contentDescription = loading })
                    }
                }
                return@Page
            }
            // (The pack a library was converted from has been uninstalled since.)
            if (pack != null && meta == null) {
                item(contentType = "empty") { EmptyState(stringResource(R.string.pack_missing), R.drawable.ic_error, error = true) }
                return@Page
            }
            item(contentType = "notice", key = "copyright") {
                Text(
                    if (meta != null && meta.license.isNotEmpty()) {
                        stringResource(R.string.pack_license_notice, meta.author.ifEmpty { meta.name }, meta.license)
                    } else stringResource(R.string.pack_copyright),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = Spacing.Space200),
                )
            }
            if (pack == null || allIcons) return@Page
        }
        val waiting = if (source == IconSource.PACK) pd == null else cur == null
        if (waiting) {
            item(contentType = "loading") {
                Box(Modifier.fillMaxWidth().padding(top = Spacing.Space700), contentAlignment = Alignment.Center) {
                    LoadingIndicator(Modifier.semantics { contentDescription = loading })
                }
            }
            return@Page
        }
        if (shownTargets.isEmpty()) {
            item(contentType = "empty") {
                EmptyState(stringResource(if (source == IconSource.PACK) R.string.no_pack_apps else R.string.no_glyph_apps), R.drawable.ic_apps)
            }
            return@Page
        }
        group(null, 1, id = "all") { _, shapes ->
            val state = when (chosenShown) {
                0 -> ToggleableState.Off
                shownTargets.size -> ToggleableState.On
                else -> ToggleableState.Indeterminate
            }
            SegmentedListItem(
                checked = state == ToggleableState.On,
                onCheckedChange = { on -> setPicked(if (on) shownTargets else emptyList()) },
                shapes = shapes,
                colors = segmentedColors(),
                verticalAlignment = listItemAlignment(),
                supportingContent = { Text(pluralStringResource(R.plurals.selected_count, chosenShown, chosenShown)) },
                trailingContent = { TriStateCheckbox(state = state, onClick = null) },
            ) { Text(stringResource(R.string.select_all)) }
        }
        if (keptCount > 0) item(contentType = "notice", key = "kept") {
            Text(
                stringResource(R.string.update_kept, NumberFormat.getIntegerInstance(locale).format(keptCount)),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = Spacing.Space200),
            )
        }
        val size = resources.getDimensionPixelSize(R.dimen.list_icon)
        if (source == IconSource.PACK && pd != null) {
            val apps = pd.apps
            group(resources.getString(R.string.pack_apps), apps.size, key = { apps[it].activityTarget }, id = "pack") { i, shapes ->
                val e = apps[i]
                val target = e.activityTarget
                val on = target in chosen
                SegmentedListItem(
                    checked = on,
                    onCheckedChange = { now -> setPicked(if (now) picked.orEmpty() + target else picked.orEmpty() - target) },
                    shapes = shapes,
                    colors = segmentedColors(),
                    verticalAlignment = listItemAlignment(),
                    // The icon the library will hold for it (in the wallpaper's colours when it is a Monet icon).
                    leadingContent = {
                        PreviewImage("pack:${pd.pack}:${meta?.versionCode}:$target:$size:${content.name}:$direct:${Store.config.genMode.id}", Spacing.Space700) {
                            LibraryMaker.packPreview(ctx, pd.pack, pd.index, pd.themed, e, content, direct, size, hometint = meta?.hometint == true)
                        }
                    },
                    trailingContent = { Checkbox(checked = on, onCheckedChange = null) },
                ) { Text(e.label) }
            }
            val masked = pd.masked
            val fallback = pd.fallback
            if (content.color && fallback != null) {
                group(resources.getString(R.string.pack_masked_apps), masked.size, key = { masked[it].activityTarget }, id = "masked") { i, shapes ->
                    val e = masked[i]
                    val target = e.activityTarget
                    val on = target in chosen
                    SegmentedListItem(
                        checked = on,
                        onCheckedChange = { now -> setPicked(if (now) picked.orEmpty() + target else picked.orEmpty() - target) },
                        shapes = shapes,
                        colors = segmentedColors(),
                        verticalAlignment = listItemAlignment(),
                        // Its colour icon as the library will hold it: its own icon with the pack's back plate and mask.
                        leadingContent = {
                            PreviewImage("pack-masked:${pd.pack}:${meta?.versionCode}:$target:$size", Spacing.Space700) {
                                LibraryMaker.masked(ctx, pd.pack, fallback, e, size)
                            }
                        },
                        trailingContent = { Checkbox(checked = on, onCheckedChange = null) },
                    ) { Text(e.label) }
                }
            }
        } else if (cur != null) {
            val custom = currentApps.filter { c -> cur.custom.any { it === c } }
            val other = currentApps.filter { c -> cur.other.any { it === c } }
            for ((header, list) in listOf(R.string.filter_custom to custom, R.string.section_other to other)) {
                if (list.isEmpty()) continue
                group(resources.getString(header), list.size, key = { list[it].entry.activityTarget }, id = "h$header") { i, shapes ->
                    val cand = list[i]
                    val target = cand.entry.activityTarget
                    val on = target in chosen
                    SegmentedListItem(
                        checked = on,
                        onCheckedChange = { now -> setPicked(if (now) picked.orEmpty() + target else picked.orEmpty() - target) },
                        shapes = shapes,
                        colors = segmentedColors(),
                        verticalAlignment = listItemAlignment(),
                        leadingContent = {
                            // The icon the library will hold for it: its Monet icon (HomeTint's, not the launcher's
                            // icon pack's), or its own colour icon when the library takes only those.
                            if (content.mono) {
                                val dark = androidx.compose.foundation.isSystemInDarkTheme()
                                PreviewImage("lib:$target:${cur.revision}:$dark", Spacing.Space700, { Previews.drawerIcon(ctx, cand.entry, size) }) {
                                    Previews.forApp(ctx, cand.entry, cur.rules, size, dark, launcher = false).bitmap
                                }
                            } else {
                                PreviewImage("app-color:$target:$size", Spacing.Space700) { LibraryMaker.colorPreview(ctx, cand.entry, size) }
                            }
                        },
                        supportingContent = { Text(Labels.source(ctx, cand.source, oplus)) },
                        trailingContent = { Checkbox(checked = on, onCheckedChange = null) },
                    ) { Text(cand.entry.label) }
                }
            }
        }
    }

    if (choosingLicense) {
        LicenseDialog(license, onDismiss = { choosingLicense = false }) {
            license = it
            choosingLicense = false
        }
    }
    val list = packs
    if (choosingPack && !list.isNullOrEmpty()) {
        // The installed packs, the one opened from a file, and an APK file to open ("": no package is named so).
        val fromFile = IconPacks.opened(pack)?.takeIf { openedFile != null }
        ChoiceDialog(
            title = stringResource(R.string.choose_pack),
            options = list.filter { it.pkg != fromFile?.pkg }.map { it.pkg to it.label } +
                listOfNotNull(fromFile?.let { it.pkg to it.name }) + ("" to stringResource(R.string.pack_file)),
            selected = pack,
            confirm = stringResource(R.string.select),
            onDismiss = { choosingPack = false },
        ) { chosenPack ->
            choosingPack = false
            if (chosenPack.isEmpty()) {
                choosePackFile()
                return@ChoiceDialog
            }
            if (chosenPack != pack) {
                closeFile()
                openedFile = null
                pack = chosenPack
                pickedPack = null
                // Its details are read off the main thread; filled in when they arrive.
                fillFrom = chosenPack
            }
        }
    }
}

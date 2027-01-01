// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package moe.shiomi.hometint.app.ui

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItemShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.material3.SmallExtendedFloatingActionButton
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.core.content.edit
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.shiomi.hometint.R
import moe.shiomi.hometint.app.data.Drafts
import moe.shiomi.hometint.app.data.IconPackExport
import moe.shiomi.hometint.app.data.IconPackExport.Record
import moe.shiomi.hometint.app.data.IconPackExport.Style
import moe.shiomi.hometint.app.data.LibraryRef
import moe.shiomi.hometint.app.data.PackColors
import moe.shiomi.hometint.app.data.PackKeys
import moe.shiomi.hometint.app.data.PackNames
import moe.shiomi.hometint.app.data.PackShape
import moe.shiomi.hometint.app.data.PackSupport
import moe.shiomi.hometint.app.data.UiTasks
import moe.shiomi.hometint.app.data.said
import moe.shiomi.hometint.format.Contacts
import moe.shiomi.hometint.format.Safe
import org.json.JSONObject

/**
 * A new icon pack, or another version of one: its name; who made it and what it is (shown on the pack's page); which
 * icons it holds; whether it updates by itself; its launcher entry (when it is made: afterwards the pack switches that
 * itself); and its page: shown or not (a small dialog instead), and with the icons, the author and such, and how to
 * use it, each as chosen. Name and description can be given in other languages too, which launchers show in those.
 */
class PackEditActivity : ComposeActivity() {
    @Composable
    override fun Content() = PackEditScreen(ActivityNav(this), intent.getStringExtra(EXTRA_PACKAGE)) { finish() }

    companion object {
        /** The pack (package) to make another version of; none: a new pack. */
        const val EXTRA_PACKAGE = "package"

        fun open(ctx: Context, pkg: String? = null) =
            ctx.startActivity(Intent(ctx, PackEditActivity::class.java).putExtra(EXTRA_PACKAGE, pkg))
    }
}

private fun authorPrefs(ctx: Context) = ctx.getSharedPreferences("ui", Context.MODE_PRIVATE)

@Composable
internal fun PackEditScreen(nav: Nav, pkg: String?, done: () -> Unit) {
    val ctx = LocalContext.current
    // The pack being edited and the names of the others (read off the main thread).
    val loaded by produceState<Pair<Record?, List<Record>>?>(null, pkg) {
        value = withContext(Dispatchers.IO) {
            val records = IconPackExport.records(ctx) + IconPackExport.pending(ctx)
            records.firstOrNull { it.pkg == pkg } to records
        }
    }
    val data = loaded ?: run {
        Page(title = stringResource(if (pkg == null) R.string.new_icon_pack else R.string.edit), onBack = nav.back) {}
        return
    }
    PackForm(nav, data.first, data.second, done)
}

@Composable
private fun PackForm(nav: Nav, r: Record?, others: List<Record>, done: () -> Unit) {
    val ctx = LocalContext.current
    val names = others.map { it.name }.toSet()
    // A new pack gets a name none of the others has ("… 2", "… 3"), so launchers' lists tell them apart.
    val base = stringResource(R.string.default_pack_name)
    val defaultName = generateSequence(1) { it + 1 }.map { if (it == 1) base else "$base $it" }.first { it !in names }
    // What the form starts with: the pack's record as it was when the form was opened, or what a new pack has. (A pack that
    // had a shape for OriginOS only has it everywhere once it is made again here: its shape is what the row says. A new
    // pack keeps its launcher entry: the pack's page is an app of its own; its switch hides it.)
    val start = rememberSaveable(saver = remember { recordSaver(ctx) }) {
        val of = r ?: Record(IconPackExport.newPackage(), defaultName, 0, Style.MONET, false, 0, "", 0, author = authorPrefs(ctx).getString("author", "").orEmpty())
        of.copy(cut = of.cut || of.style == Style.COLOR && of.shape != PackShape.SYSTEM && of.shape != PackShape.OPEN)
    }
    // What was typed here before and the page left: there again, unless the record has changed since. (Kept for the pack the
    // form was opened for, also when that is deleted meanwhile and the page made anew.)
    val draftKey = rememberSaveable { Drafts.packKey(r?.pkg) }
    val state = rememberSaveable { Drafts.stateOf(r) }
    val held = heldFormKey("pack_edit")
    val draft = rememberDraft(held) { Drafts.pack(ctx, draftKey, start, state) }
    val first = draft ?: start
    val name = rememberTextFieldState(first.name)
    val author = rememberTextFieldState(first.author)
    val description = rememberTextFieldState(first.description)
    val homepage = rememberTextFieldState(first.homepage.orEmpty())
    // Its package (chosen once, when it is made: another one is another app) and the version name it shows.
    val packageName = rememberTextFieldState(first.pkg)
    val versionName = rememberTextFieldState(first.versionName.orEmpty())
    val ownPackages = others.mapTo(HashSet()) { it.pkg }
    // A new pack is signed with the author's key when there is one, else this phone's (PackKeys).
    val newSigner by produceState<String?>(null) { value = withContext(Dispatchers.IO) { runCatching { PackKeys.forNewPack(ctx) }.getOrNull() } }
    var style by rememberSaveable { mutableStateOf(first.style) }
    var auto by rememberSaveable { mutableStateOf(first.auto) }
    // (Offered as Settings says; hidden, the pack keeps the one it has.)
    var shape by rememberSaveable { mutableStateOf(first.shape) }
    val shapeOffered = remember { PackShape.offered(ctx) }
    // Colour icons cut to that shape themselves, for every launcher.
    var cut by rememberSaveable { mutableStateOf(first.cut) }
    var iconSize by rememberSaveable { mutableFloatStateOf(first.size) }
    // (What this style can't have counts as none, and is back when the style is.)
    val look = start.copy(style = style, shape = shape, cut = cut, size = iconSize).fitted()
    val packShape = look.shape
    val packCut = look.cut
    val packSize = look.size
    val largest = largestSize(style, packCut)
    // The colours of its Monet icons: the wallpaper's (null), black and white, or the hue last chosen here.
    var tint by rememberSaveable { mutableStateOf(first.tint) }
    var hue by rememberSaveable { mutableIntStateOf(first.tint?.takeIf { it != PackColors.PLAIN } ?: moe.shiomi.hometint.app.Theming.hueOf(moe.shiomi.hometint.app.Theming.seed(ctx))) }
    var range by rememberSaveable { mutableStateOf(first.range) }
    var hidden by rememberSaveable { mutableStateOf(first.hidden) }
    var page by rememberSaveable { mutableStateOf(first.page) }
    var preview by rememberSaveable { mutableStateOf(first.preview) }
    var about by rememberSaveable { mutableStateOf(first.about) }
    var guide by rememberSaveable { mutableStateOf(first.guide) }
    var advanced by rememberSaveable { mutableStateOf(false) }
    // Name and description in other languages; the language being added or edited in a dialog.
    var translations by rememberSaveable(stateSaver = TranslationsSaver) { mutableStateOf(first.translations) }
    var picking by rememberSaveable { mutableStateOf(false) }
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    // Ways to support the author and where icon requests go (both optional, shown on the pack's page).
    var support by rememberSaveable(stateSaver = SupportSaver) { mutableStateOf(first.support) }
    val request = rememberTextFieldState(first.request.orEmpty())
    var choosingKind by rememberSaveable { mutableStateOf(false) }
    // The support entry in its dialog: its kind, and its place (-1: a new one).
    var supportKind by rememberSaveable { mutableStateOf<PackSupport.Kind?>(null) }
    var supportAt by rememberSaveable { mutableIntStateOf(-1) }
    // How to reach the author (optional, shown on the pack's page); the contact in its dialog: its kind, its place (-1: new).
    var contacts by rememberSaveable(stateSaver = ContactSaver) { mutableStateOf(first.contacts) }
    var choosingContact by rememberSaveable { mutableStateOf(false) }
    var contactKind by rememberSaveable { mutableStateOf<Contacts.Kind?>(null) }
    var contactAt by rememberSaveable { mutableIntStateOf(-1) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val resources = LocalResources.current
    // The form as [c] has it.
    fun fill(c: Record) {
        name.setTextAndPlaceCursorAtEnd(c.name)
        author.setTextAndPlaceCursorAtEnd(c.author)
        description.setTextAndPlaceCursorAtEnd(c.description)
        homepage.setTextAndPlaceCursorAtEnd(c.homepage.orEmpty())
        packageName.setTextAndPlaceCursorAtEnd(c.pkg)
        versionName.setTextAndPlaceCursorAtEnd(c.versionName.orEmpty())
        request.setTextAndPlaceCursorAtEnd(c.request.orEmpty())
        style = c.style
        auto = c.auto
        shape = c.shape
        cut = c.cut
        iconSize = c.size
        tint = c.tint
        c.tint?.takeIf { it != PackColors.PLAIN }?.let { hue = it }
        range = c.range
        hidden = c.hidden
        page = c.page
        preview = c.preview
        about = c.about
        guide = c.guide
        translations = c.translations
        support = c.support
        contacts = c.contacts
    }
    // Pack [of] as the form has it now (as it is kept: without invisible characters, never cut within one). Its package and
    // its launcher entry are chosen here for a new one only.
    fun typed(of: Record): Record = of.copy(
        pkg = if (r == null) packageName.text.toString().trim() else of.pkg,
        name = Safe.text(name.text.toString(), LibraryRef.NAME_MAX),
        style = style,
        hidden = if (r == null) hidden else of.hidden,
        auto = auto,
        author = Safe.text(author.text.toString(), LibraryRef.AUTHOR_MAX),
        description = Safe.text(description.text.toString(), LibraryRef.DESCRIPTION_MAX, multiline = true),
        homepage = Safe.https(homepage.text.toString()),
        page = page,
        preview = preview,
        about = about,
        guide = guide,
        translations = translations,
        request = PackSupport.email(request.text.toString()),
        support = support,
        versionName = PackNames.version(versionName.text.toString()),
        contacts = contacts,
        shape = shape,
        cut = cut,
        size = iconSize,
        range = range,
        tint = tint,
    ).fitted()
    val beingMade = rememberDraftKeeper(draftKey, state) { Drafts.changed(start.fitted(), typed(start)) }
    // A support entry or contact removed, or a draft brought back: its Undo held outside the page (a rotation keeps it); an
    // entry is put back where it was in the list as it is then.
    HeldMessages(held, snackbar) { m ->
        @Suppress("UNCHECKED_CAST")
        when (m.tag) {
            TAG_DRAFT -> fill(start)
            TAG_SUPPORT -> {
                val (at, e) = (m.data as? Pair<Int, PackSupport.Entry>) ?: return@HeldMessages
                if (e !in support && support.size < PackSupport.MAX_ENTRIES) support = support.toMutableList().apply { add(at.coerceAtMost(size), e) }
            }
            TAG_CONTACT -> {
                val (at, c) = (m.data as? Pair<Int, Contacts.Entry>) ?: return@HeldMessages
                if (c !in contacts && contacts.size < Contacts.MAX_ENTRIES) contacts = contacts.toMutableList().apply { add(at.coerceAtMost(size), c) }
            }
        }
    }
    val uiLocale = LocalConfiguration.current.locales[0]
    fun languageName(tag: String) = Locale.forLanguageTag(tag).getDisplayName(uiLocale)
    val nameText = Safe.text(name.text.toString(), LibraryRef.NAME_MAX)
    val homepageText = homepage.text.toString().trim()
    val homepageOk = homepageText.isEmpty() || Safe.https(homepageText) != null
    val requestText = request.text.toString().trim()
    val requestOk = requestText.isEmpty() || PackSupport.email(requestText) != null
    val pkgText = packageName.text.toString().trim()
    // A new pack's package: its form checked as typed; whether an app here has it asks the package manager, off the
    // main thread (once per name), and again when the pack is made.
    fun packageForm(p: String) = r != null || (PackNames.valid(p) && p !in ownPackages)
    suspend fun packageFree(p: String) = r != null || withContext(Dispatchers.IO) { p !in ownPackages && PackNames.free(ctx, p) }
    val pkgFree by produceState<Boolean?>(null, pkgText) { value = packageFree(pkgText) }
    // (Made once: the check before it takes a moment.)
    var making by remember { mutableStateOf(false) }
    val versionText = versionName.text.toString().trim()
    val versionOk = versionText.isEmpty() || PackNames.version(versionText) != null
    // What only matters to others who get the pack, folded away while it is new (but not what a draft brought back).
    var forOthers by rememberSaveable { mutableStateOf(r != null || draft != null) }
    val listState = rememberLazyListState()
    // What still has to be put right before it can be made (the button says it and goes there), if anything.
    fun missing(): Pair<Int, String>? = when {
        nameText.isEmpty() -> R.string.name_required to "name"
        !packageForm(pkgText) -> R.string.pack_package_invalid to "advanced:group"
        pkgFree != true -> R.string.pack_package_taken to "advanced:group"
        !versionOk -> R.string.pack_version_invalid to "advanced:group"
        !homepageOk -> R.string.homepage_invalid to "advanced:group"
        !requestOk -> R.string.email_invalid to "g:requests:0"
        else -> null
    }
    val action = stringResource(if (r == null) R.string.create else R.string.update)
    val pageHeader = stringResource(R.string.pack_page)
    // Its icons as the options above have them.
    val packTint = tint.takeIf { style == Style.MONET }
    val sample = remember(style, packShape, packCut, packSize, packTint) {
        (r ?: Record("", "", 0, style, false, 0, "", 0)).copy(style = style, shape = packShape, cut = packCut, size = packSize, tint = packTint)
    }
    val previewData = rememberPreviewData(sample).value
    val familiar = rememberFamiliar(previewData)
    val colorLargest = rememberLargest(previewData, packCut)
    val sizeEnd = if (style == Style.COLOR) colorLargest else largest
    val supportHeader = stringResource(R.string.support_author)
    val contactsHeader = stringResource(R.string.community_contacts)
    val requestsHeader = stringResource(R.string.pack_requests)
    val languagesHeader = stringResource(R.string.pack_languages)

    Page(
        title = stringResource(if (r == null) R.string.new_icon_pack else R.string.edit),
        onBack = nav.back,
        snackbar = snackbar,
        fabSpace = true,
        listState = listState,
        fab = {
            SmallExtendedFloatingActionButton(
                text = { Text(action) },
                icon = { Icon(painterResource(if (r == null) R.drawable.ic_add else R.drawable.ic_refresh), contentDescription = action) },
                onClick = click@{
                    if (making) return@click
                    val wrong = missing()
                    if (wrong != null) {
                        val (text, key) = wrong
                        if (key != "name") forOthers = true
                        if (key == "advanced:group") advanced = true
                        scope.launch { listState.revealItem(key) }
                        scope.launch {
                            snackbar.currentSnackbarData?.dismiss()
                            snackbar.showSnackbar(resources.getString(text), withDismissAction = true)
                        }
                        return@click
                    }
                    making = true
                    val now = typed(r ?: start)
                    scope.launch {
                        // (Installed meanwhile under that name: said, nothing made.)
                        if (!packageFree(pkgText)) {
                            making = false
                            snackbar.currentSnackbarData?.dismiss()
                            snackbar.showSnackbar(resources.getString(R.string.pack_package_taken), withDismissAction = true, duration = SnackbarDuration.Long)
                            return@launch
                        }
                        // (The key may still be on its way, or can't be read: said, nothing made.)
                        val signer = r?.signer ?: newSigner ?: withContext(Dispatchers.IO) { runCatching { PackKeys.forNewPack(ctx) } }.getOrElse { e ->
                            making = false
                            snackbar.currentSnackbarData?.dismiss()
                            snackbar.showSnackbar(resources.getString(R.string.pack_failed, e.said()), withDismissAction = true, duration = SnackbarDuration.Long)
                            return@launch
                        }
                        authorPrefs(ctx).edit { putString("author", now.author) }
                        // (On OriginOS the previews show the chosen pack's shape.)
                        if (r != null && r.shape != packShape) moe.shiomi.hometint.app.data.Previews.clear()
                        // (A new pack's draft goes once its record has what was typed: making it may fail or be given up.
                        // Another version's goes once that is installed and the record says the same: Drafts.prune.)
                        IconPackExport.Task.export(ctx, now.copy(versionCode = (r?.versionCode ?: 0) + 1, signer = signer),
                            ended = if (r == null) beingMade() else ({}))
                        done()
                    }
                },
            )
        },
    ) {
        // What the pack's page says about it.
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
        // What it holds and how it behaves.
        val behaviour = buildList {
            add("style")
            if (style == Style.MONET) add("colors")
            if (packTint != null && packTint != PackColors.PLAIN) add("hue")
            // (A Monet icon has the launcher's shape: only OriginOS takes one from the pack.)
            if (shapeOffered || style == Style.COLOR) add("shape")
            add("size")
            add("range")
            add("auto")
            if (r == null) add("hidden")
        }
        group(null, behaviour.size, id = "pack") { i, shapes ->
            when (behaviour[i]) {
                "style" -> ChoiceRow(
                    stringResource(R.string.pack_style), shapes,
                    listOf(Style.MONET to stringResource(R.string.section_mono), Style.COLOR to stringResource(R.string.section_color)),
                    style,
                ) { style = it }
                "colors" -> ChoiceRow(
                    stringResource(R.string.pack_colors), shapes,
                    listOf(
                        null to stringResource(R.string.pack_colors_wallpaper),
                        PackColors.PLAIN to stringResource(R.string.pack_colors_plain),
                        hue to stringResource(R.string.pack_colors_own),
                    ),
                    tint,
                ) { tint = it }
                "hue" -> HueItem(hue, stringResource(R.string.pack_hue), shapes) {
                    hue = it
                    tint = it
                }
                "shape" -> ChoiceRow(
                    stringResource(R.string.pack_shape), shapes,
                    // (Null: the icons as the library has them.)
                    listOfNotNull(
                        (null to stringResource(R.string.shape_keep)).takeIf { style == Style.COLOR },
                        PackShape.SYSTEM to stringResource(R.string.pack_shape_default),
                        PackShape.CIRCLE to stringResource(R.string.pack_shape_circle),
                        PackShape.SQUARE to stringResource(R.string.pack_shape_square),
                        PackShape.COOKIE to stringResource(R.string.pack_shape_cookie),
                        PackShape.ARCH to stringResource(R.string.pack_shape_arch),
                        PackShape.OPEN to stringResource(R.string.pack_shape_open),
                    ).filter { (it, _) -> it != PackShape.OPEN || style == Style.COLOR && (shapeOffered || packShape == PackShape.OPEN) },
                    packShape.takeIf { style != Style.COLOR || packCut || it == PackShape.OPEN },
                    // (ColorOS reads the same icon map as OriginOS, and shows the whole pictures in it too.)
                    supporting = when {
                        packShape == PackShape.OPEN -> stringResource(R.string.pack_shape_open_summary)
                        style != Style.COLOR -> stringResource(R.string.pack_shape_summary)
                        !packCut && shapeOffered -> stringResource(R.string.pack_shape_keep_summary)
                        else -> null
                    },
                ) {
                    shape = it ?: PackShape.SYSTEM
                    cut = it != null && it != PackShape.OPEN
                }
                "size" -> ScaleItem(packSize.coerceAtMost(sizeEnd), stringResource(R.string.scale), shapes, sizeEnd, overline = true) { iconSize = it }
                "range" -> ChoiceRow(
                    stringResource(R.string.pack_range), shapes,
                    listOf(
                        IconPackExport.Range.ALL to stringResource(R.string.range_all),
                        IconPackExport.Range.USABLE to stringResource(R.string.range_usable),
                        IconPackExport.Range.INSTALLED to stringResource(R.string.range_installed),
                    ),
                    range,
                ) { range = it }
                "auto" -> SwitchItem(stringResource(R.string.pack_auto_update), auto, shapes) { auto = it }
                // (When it is made: afterwards the pack switches its launcher entry itself.)
                else -> SwitchItem(stringResource(R.string.hide_icon), hidden, shapes) { hidden = it }
            }
        }

        // Its icons as they are now.
        item(contentType = "look", key = "look") {
            Box(Modifier.padding(top = Spacing.Space200).fillMaxWidth().clip(MaterialTheme.shapes.large).background(MaterialTheme.colorScheme.surfaceBright)) {
                IconStrip(previewData, familiar, isDark(), Spacing.Space600, Modifier.padding(horizontal = Spacing.Space200, vertical = Spacing.Space150), color = style == Style.COLOR)
            }
        }
        // For whoever else gets the pack: who made it, what it is, its page.
        if (r == null) expandableGroup("others", R.string.pack_for_others, forOthers, { forOthers = !forOthers }, 0) { _, _ -> }
        if (!forOthers) return@Page
        item(contentType = "field", key = "author") {
            OutlinedTextField(
                state = author,
                label = { Text(stringResource(R.string.library_author)) },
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
        // The same in other languages: one row each (its name, else its description), and one to add another.
        val languages = translations.keys.sortedBy { languageName(it) }
        val canAdd = languages.size < IconPackExport.LANGUAGES.size
        group(languagesHeader, languages.size + if (canAdd) 1 else 0, id = "languages") { i, shapes ->
            if (i < languages.size) {
                val t = translations.getValue(languages[i])
                NavItem(R.drawable.ic_language, languageName(languages[i]), t.name.ifEmpty { t.description }, shapes) { editing = languages[i] }
            } else {
                NavItem(R.drawable.ic_add, stringResource(R.string.add_language), null, shapes) { picking = true }
            }
        }
        // Less used: the homepage, folded away in an expandable group.
        // (The package only while the pack is new; the version name is shown in place of the version code.)
        val advancedRows = buildList {
            if (r == null) add("package")
            add("version")
            add("homepage")
        }
        expandableGroup("advanced", R.string.advanced_options, advanced, { advanced = !advanced }, advancedRows.size) { i, shapes ->
            when (advancedRows[i]) {
                "package" -> TextFieldRow(
                    stringResource(R.string.pack_package), packageName, shapes, KeyboardType.Ascii,
                    error = stringResource(R.string.pack_package_invalid),
                    check = { packageFree(it) },
                    refused = stringResource(R.string.pack_package_taken),
                ) { packageForm(it.trim()) }
                "version" -> TextFieldRow(
                    stringResource(R.string.pack_version_name), versionName, shapes, KeyboardType.Ascii,
                    error = stringResource(R.string.pack_version_invalid),
                ) { it.isEmpty() || PackNames.version(it) != null }
                else -> TextFieldRow(
                    stringResource(R.string.library_homepage), homepage, shapes, KeyboardType.Uri,
                    error = stringResource(R.string.homepage_invalid),
                ) { it.isEmpty() || Safe.https(it) != null }
            }
        }

        // The pack's page, and what it shows (without it, opening the pack shows a small dialog).
        val pageRows = if (page) 4 else 1
        group(pageHeader, pageRows, id = "page") { i, shapes ->
            when (i) {
                0 -> SwitchItem(stringResource(R.string.pack_page_show), page, shapes) { page = it }
                1 -> SwitchItem(stringResource(R.string.pack_page_preview), preview, shapes) { preview = it }
                2 -> SwitchItem(stringResource(R.string.pack_page_about), about, shapes) { about = it }
                else -> SwitchItem(stringResource(R.string.pack_page_guide), guide, shapes) { guide = it }
            }
        }

        // How to reach the author, then ways to support them, for whoever has the pack: one row each (tap to edit, the
        // bin to remove, with Undo), and one to add another.
        contactGroup(
            contactsHeader, contacts,
            onEdit = { i -> contactKind = contacts[i].kind; contactAt = i },
            onRemove = { i ->
                val c = contacts[i]
                contacts = contacts.filterIndexed { j, _ -> j != i }
                UiTasks.say(held, UiTasks.Message({ it.getString(R.string.support_removed, c.shown) }, action = R.string.undo, tag = TAG_CONTACT, data = i to c))
            },
            onAdd = { choosingContact = true },
        )
        supportGroup(
            supportHeader, support,
            onEdit = { i -> supportKind = support[i].kind; supportAt = i },
            onRemove = { i ->
                val e = support[i]
                support = support.filterIndexed { j, _ -> j != i }
                UiTasks.say(held, UiTasks.Message({ it.getString(R.string.support_removed, e.label) }, action = R.string.undo, tag = TAG_SUPPORT, data = i to e))
            },
            onAdd = { choosingKind = true },
        )
        // Icon requests: the address they go to (empty: the pack takes none).
        group(requestsHeader, 1, id = "requests") { _, shapes ->
            TextFieldRow(
                stringResource(R.string.pack_request_email), request, shapes, KeyboardType.Email,
                error = stringResource(R.string.email_invalid),
            ) { it.isEmpty() || PackSupport.email(it) != null }
        }
    }
    if (picking) {
        val options = IconPackExport.LANGUAGES.filter { it !in translations }.map { it to languageName(it) }.sortedBy { it.second }
        ChoiceDialog(stringResource(R.string.add_language), options, null, stringResource(R.string.add), onDismiss = { picking = false }) {
            picking = false
            editing = it
        }
    }
    editing?.let { tag ->
        TranslationDialog(languageName(tag), translations[tag], onDismiss = { editing = null }) { t ->
            translations = if (t == null) translations - tag else translations + (tag to t)
            editing = null
        }
    }
    if (choosingKind) {
        SupportKindDialog(support, onDismiss = { choosingKind = false }) {
            choosingKind = false
            supportKind = it
            supportAt = -1
        }
    }
    if (choosingContact) {
        ContactKindDialog(onDismiss = { choosingContact = false }) {
            choosingContact = false
            contactKind = it
            contactAt = -1
        }
    }
    contactKind?.let { kind ->
        ContactDialog(kind, contacts.getOrNull(contactAt), onDismiss = { contactKind = null }) { c ->
            contacts = if (contactAt in contacts.indices) contacts.mapIndexed { j, old -> if (j == contactAt) c else old } else contacts + c
            contactKind = null
        }
    }
    supportKind?.let { kind ->
        SupportDialog(kind, support.getOrNull(supportAt), onDismiss = { supportKind = null }) { e ->
            support = if (supportAt in support.indices) support.mapIndexed { j, old -> if (j == supportAt) e else old } else support + e
            supportKind = null
        }
    }
}

/** The [hue] of a pack's Monet icons: the colours it makes, and a slider over all of them. */
@Composable
private fun HueItem(hue: Int, label: String, shapes: ListItemShapes, onChange: (Int) -> Unit) {
    val state = remember(hue) { SliderState(hue.toFloat(), 0, 0f..PackColors.MAX_HUE.toFloat()) }
    val now = Math.round(state.value)
    val dark = isDark()
    val (back, glyph) = remember(now, dark) { PackColors.pair(now, dark) }
    SegmentedListItem(
        verticalAlignment = listItemAlignment(),
        shapes = shapes,
        colors = segmentedColors(),
        leadingContent = {
            Box(Modifier.size(Spacing.Space500).clip(CircleShape).background(Color(back)), contentAlignment = Alignment.Center) {
                Icon(painterResource(R.drawable.ic_palette), contentDescription = null, tint = Color(glyph))
            }
        },
        supportingContent = {
            Slider(
                state = state,
                onValueChange = { state.value = Math.round(it).toFloat() },
                onValueChangeFinished = { onChange(Math.round(state.value)) },
                modifier = Modifier.semantics {
                    contentDescription = label
                    stateDescription = now.toString()
                },
            )
        },
    ) { Text(label, modifier = Modifier.clearAndSetSemantics {}) }
}

/** The largest icons a pack of [style] has: whole ([cut]: each to a shape), they fill their place already. */
private fun largestSize(style: Style, cut: Boolean): Float =
    if (style == Style.COLOR) moe.shiomi.hometint.core.ColorLook.largest(cut) else moe.shiomi.hometint.core.Keys.MAX_SCALE

/** This pack with the shape, cut, size and colours its style can have. */
private fun Record.fitted(): Record {
    val shape = shape.takeIf { it in PackShape.choices(style == Style.COLOR) } ?: PackShape.SYSTEM
    val cut = cut && style == Style.COLOR && shape != PackShape.OPEN
    return copy(shape = shape, cut = cut, size = size.coerceAtMost(largestSize(style, cut)), tint = tint.takeIf { style == Style.MONET })
}

/** Kept across rotation as it is saved. */
private fun recordSaver(ctx: Context) = Saver<Record, String>(
    save = { IconPackExport.json(it).toString() },
    restore = { IconPackExport.record(ctx, JSONObject(it)) },
)

/** Kept across rotation: tag, name, description, tag, … */
private val TranslationsSaver = Saver<Map<String, IconPackExport.Text>, ArrayList<String>>(
    save = { m -> ArrayList<String>().apply { m.forEach { (tag, t) -> add(tag); add(t.name); add(t.description) } } },
    restore = { l -> l.chunked(3).filter { it.size == 3 }.associate { (tag, name, description) -> tag to IconPackExport.Text(name, description) } },
)

/**
 * The pack's name and description in one language ([title]): saved once either is filled in and something changed;
 * with both cleared, an added language is removed again.
 */
@Composable
private fun TranslationDialog(title: String, initial: IconPackExport.Text?, onDismiss: () -> Unit, onSave: (IconPackExport.Text?) -> Unit) {
    val name = rememberTextFieldState(initial?.name.orEmpty())
    val description = rememberTextFieldState(initial?.description.orEmpty())
    val n = Safe.text(name.text.toString(), LibraryRef.NAME_MAX)
    val d = Safe.text(description.text.toString(), LibraryRef.DESCRIPTION_MAX, multiline = true)
    val empty = n.isEmpty() && d.isEmpty()
    val changed = n != initial?.name.orEmpty() || d != initial?.description.orEmpty()
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.Space100)) {
                OutlinedTextField(
                    state = name,
                    label = { Text(stringResource(R.string.library_name)) },
                    lineLimits = TextFieldLineLimits.SingleLine,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                )
                OutlinedTextField(
                    state = description,
                    label = { Text(stringResource(R.string.library_description)) },
                    lineLimits = TextFieldLineLimits.MultiLine(minHeightInLines = 2, maxHeightInLines = 5),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            if (empty && initial != null) {
                TextButton(shapes = ButtonDefaults.shapes(), onClick = { onSave(null) }) { Text(stringResource(R.string.remove)) }
            } else {
                TextButton(shapes = ButtonDefaults.shapes(), enabled = !empty && changed, onClick = { onSave(IconPackExport.Text(n, d)) }) {
                    Text(stringResource(R.string.save))
                }
            }
        },
        dismissButton = { TextButton(shapes = ButtonDefaults.shapes(), onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) } },
    )
}

/** A row that is a switch (the row's click changes it), as on HomeTint's other pages. */
@Composable
private fun SwitchItem(label: String, on: Boolean, shapes: androidx.compose.material3.ListItemShapes, change: (Boolean) -> Unit) {
    SegmentedListItem(
        onClick = { change(!on) },
        shapes = shapes,
        colors = segmentedColors(),
        verticalAlignment = listItemAlignment(),
        modifier = Modifier.switchRow(on),
        trailingContent = { SettingSwitch(on) },
    ) { Text(label) }
}

/** The pack page's held message for a removed support entry (data: its place and the entry). */
private const val TAG_SUPPORT = "support"
private const val TAG_CONTACT = "contact"

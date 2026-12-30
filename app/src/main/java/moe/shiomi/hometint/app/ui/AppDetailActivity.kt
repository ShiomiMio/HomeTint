// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package moe.shiomi.hometint.app.ui

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.ListItemShapes
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.core.graphics.scale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.shiomi.hometint.R
import moe.shiomi.hometint.app.CommunityFeature
import moe.shiomi.hometint.app.Launchers
import moe.shiomi.hometint.app.Theming
import moe.shiomi.hometint.app.UiPrefs
import moe.shiomi.hometint.app.data.AppEntry
import moe.shiomi.hometint.app.data.AppRule
import moe.shiomi.hometint.app.data.Apps
import moe.shiomi.hometint.app.data.ColorRule
import moe.shiomi.hometint.app.data.ColorShape
import moe.shiomi.hometint.app.data.Failures
import moe.shiomi.hometint.app.data.Glyphs
import moe.shiomi.hometint.app.data.IconPacks
import moe.shiomi.hometint.app.data.LauncherPackGlyph
import moe.shiomi.hometint.app.data.Libraries
import moe.shiomi.hometint.app.data.Origin
import moe.shiomi.hometint.app.data.PictureIcon
import moe.shiomi.hometint.app.data.PictureImport
import moe.shiomi.hometint.app.data.Previews
import moe.shiomi.hometint.app.data.Sources
import moe.shiomi.hometint.app.data.Store
import moe.shiomi.hometint.app.data.UiTasks
import moe.shiomi.hometint.app.data.said
import moe.shiomi.hometint.core.GenMode
import moe.shiomi.hometint.core.MonoGenerator
import moe.shiomi.hometint.core.Resolver
import moe.shiomi.hometint.core.Rules

/** One app: where its home-screen glyph comes from, how it is generated, and its size. */
class AppDetailActivity : ComposeActivity() {
    override val dest get() = intent.getStringExtra(AppsActivity.EXTRA_COMPONENT)?.let { Dest.AppDetail(it) }

    @Composable
    override fun Content() {
        val component = intent.getStringExtra(AppsActivity.EXTRA_COMPONENT)
        if (component == null) {
            LaunchedEffect(Unit) { finish() }
            return
        }
        AppDetailScreen(component, ActivityNav(this), androidx.core.content.IntentCompat.getParcelableExtra(intent, EXTRA_PICTURE, Uri::class.java),
            if (intent.hasExtra(EXTRA_COLOR)) intent.getBooleanExtra(EXTRA_COLOR, false) else null)
    }

    companion object {
        /** A picture shared with HomeTint for this app (SharePictureActivity), to be made its icon. */
        const val EXTRA_PICTURE = "picture"

        /** Opens on its colour icon (or its Monet one); without it, on the kind the home screen shows. */
        const val EXTRA_COLOR = "color"
    }
}

/** [kind]: what it gives is known before it is chosen (drawn in its row); the others are picked first ([icon]). */
private enum class Option(val label: Int, val icon: Int, val kind: Rules.Kind? = null) {
    AUTO(R.string.opt_auto, R.drawable.ic_sync, Rules.Kind.AUTO), NATIVE(R.string.stage_native, R.drawable.ic_apps, Rules.Kind.NATIVE),
    SYSTEM(R.string.stage_system, R.drawable.ic_apps, Rules.Kind.SYSTEM), GENERATED(R.string.stage_generated, R.drawable.ic_apps, Rules.Kind.GENERATED),
    LIBRARY(R.string.stage_library, R.drawable.ic_collections), PACK(R.string.opt_pack, R.drawable.ic_grid_view),
    IMAGE(R.string.opt_image, R.drawable.ic_file_open), MONO(R.string.opt_mono, R.drawable.ic_file_open),
    BORROW_APP(R.string.source_borrow_app, R.drawable.ic_apps), BORROW_REDRAW(R.string.source_borrow_redraw, R.drawable.ic_apps),
    NONE(R.string.source_art, R.drawable.ic_apps, Rules.Kind.NONE),
}

/** What a picked picture is imported as (AppDetailContent's crop step). */
private const val IMPORT_IMAGE = "image"
private const val IMPORT_MONO = "mono"
private const val IMPORT_COLOR = "color"

/** Where an app's colour icon comes from (drawer, search, recents; home where it has no Monet icon). */
private enum class ColorOption(val label: Int, val icon: Int) {
    AUTO(R.string.opt_auto, R.drawable.ic_sync), SYSTEM(R.string.color_icon_system, R.drawable.ic_apps),
    LIBRARY(R.string.stage_library, R.drawable.ic_collections), PACK(R.string.opt_pack, R.drawable.ic_grid_view),
    IMAGE(R.string.color_image, R.drawable.ic_file_open),
}

private fun colorOptionOf(r: ColorRule?): ColorOption = when {
    r == null -> ColorOption.AUTO
    r.file == null -> ColorOption.SYSTEM
    r.from == "library" -> ColorOption.LIBRARY
    r.from == "pack" -> ColorOption.PACK
    else -> ColorOption.IMAGE
}

private class Info(
    val native: Boolean,
    val system: Boolean,
    val auto: Resolver.Source,
    val source: Resolver.Source,
    /** The launcher's icon pack gives the glyph (LauncherPackGlyph): now, and for Auto. */
    val pack: Boolean,
    val autoPack: Boolean,
    val packs: Boolean,
    val redraws: Boolean,
    /** What colour icon Auto gives now: the first applied library with one for this app (its name); null: the system's. */
    val colorAuto: String?,
)

/** What "Add to icon library" can save for an app. */
private enum class SaveKind(val label: Int) {
    NATIVE(R.string.stage_native), SYSTEM(R.string.stage_system), GENERATED(R.string.stage_generated), CURRENT(R.string.current_icon),
}

@Composable
internal fun AppDetailScreen(component: String, nav: Nav, shared: Uri? = null, colorFirst: Boolean? = null) {
    val ctx = LocalContext.current
    val cn = remember(component) { ComponentName.unflattenFromString(component) }
    // The app list is usually cached by the list page; when it isn't (restored process), load it off the main thread.
    val cached = remember(component) { Apps.cached()?.let { list -> list.firstOrNull { it.component == cn } } }
    val loaded by produceState(if (cached != null) cached to true else null to false, component) {
        if (!value.second) {
            // Not in the cached list: maybe installed since it was loaded, so reload it.
            value = withContext(Dispatchers.IO) { Apps.load(ctx, refresh = Apps.cached() != null).firstOrNull { it.component == cn } } to true
        }
    }
    val (entry, done) = loaded
    when {
        !done -> Box(Modifier.fillMaxSize().background(pageColor()))
        entry == null -> LaunchedEffect(component) { nav.back?.invoke() }
        else -> AppDetailContent(entry, nav, shared, colorFirst)
    }
}

@Composable
private fun AppDetailContent(entry: AppEntry, nav: Nav, shared: Uri?, colorFirst: Boolean?) {
    val ctx = LocalContext.current
    val resources = LocalResources.current
    val editor = remember(entry) { AppEditor(ctx.applicationContext, entry) }
    val tick = Store.tick.intValue
    val rule = remember(tick) { Apps.ruleFor(Store.config, entry).second }
    val selected = optionOf(rule)
    val info by produceState<Info?>(null, tick, localeKey()) { value = withContext(Dispatchers.IO) { info(ctx, entry) } }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var saving by rememberSaveable { mutableStateOf(false) }
    val savedName = stringResource(R.string.saved_library)
    // (Its messages and failures are its own: another app's page may be open beside it.)
    val page = "app:" + entry.activityTarget
    val held = heldKey(page)
    HeldMessages(held, snackbar)
    fun fail(name: String? = null, e: Throwable? = null) = pictureFailed(page, name, e)
    // The Monet icon's settings, or the colour icon's.
    var color by rememberSaveable { mutableStateOf(colorFirst ?: UiPrefs.showsColor(ctx)) }
    // The sources to choose from are open.
    var changing by rememberSaveable { mutableStateOf(false) }
    // The settings before [change], for the Undo of the message that follows.
    fun changed(before: AppEditor.Before) {
        Failures.clear(page, "picture")
        if (editor.current().same(before)) return
        UiTasks.say(held, UiTasks.Message({ it.getQuantityString(R.plurals.changed_apps, 1, 1) }, action = R.string.undo, act = { editor.restore(before) }))
    }
    fun change(change: () -> Unit) {
        val before = editor.current()
        change()
        changed(before)
    }
    fun changeLater(change: suspend () -> Boolean) = scope.launch {
        val before = editor.current()
        if (change()) changed(before) else fail()
    }

    val pickIcon = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        val d = res.data
        if (res.resultCode != Activity.RESULT_OK || d == null) return@rememberLauncherForActivityResult
        d.getStringExtra(IconPickerActivity.EXTRA_FILE)?.let { file ->
            change {
                editor.setRule(AppRule(Rules.Kind.FILE, file, null, rule?.scale ?: 1f, Origin(Origin.KIND_LIBRARY,
                    library = d.getStringExtra(IconPickerActivity.EXTRA_LIBRARY), name = d.getStringExtra(IconPickerActivity.EXTRA_NAME))))
            }
        }
        val pack = d.getStringExtra(IconPickerActivity.EXTRA_PACK)
        val drawable = d.getStringExtra(IconPickerActivity.EXTRA_DRAWABLE)
        if (pack != null && drawable != null) changeLater { editor.fromPack(pack, drawable) }
        d.getStringExtra(IconPickerActivity.EXTRA_PKG)?.let {
            changeLater {
                editor.borrow(AppRule(Rules.Kind.REDRAW, it, scale = rule?.scale ?: 1f), savedName)
                true
            }
        }
    }
    val pickApp = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        val cn = res.data?.getStringExtra(AppsActivity.EXTRA_COMPONENT)?.let(ComponentName::unflattenFromString)
        if (res.resultCode == Activity.RESULT_OK && cn != null) {
            changeLater {
                editor.borrow(AppRule(Rules.Kind.PKG, cn.packageName + "/" + cn.className, scale = rule?.scale ?: 1f), savedName)
                true
            }
        }
    }
    // Colour icon: from a library or an icon pack (picker), or an image.
    val colorRule = remember(tick) { Store.config.colorRules[editor.target] }
    // A picked picture is read, cropped (CropActivity), then made the icon it was picked for ([importing]: one of
    // IMPORT_*, kept with its file name while the crop page is open).
    var importing by rememberSaveable { mutableStateOf<String?>(null) }
    var importName by rememberSaveable { mutableStateOf<String?>(null) }
    val crop = rememberLauncherForActivityResult(CropActivity.Pick()) { b ->
        val kind = importing
        val name = importName
        importing = null
        importName = null
        if (b == null || kind == null) return@rememberLauncherForActivityResult
        scope.launch {
            val before = editor.current()
            // (Filling the icon, a colour icon is cut to the system's shape: the picture's square edge is never seen.)
            val ok = if (kind == IMPORT_COLOR) {
                editor.colorFromPicture(b.picture, if (b.fit == PictureIcon.Fit.FILL) ColorShape.SYSTEM else colorRule?.shape ?: ColorShape.KEEP)
            } else editor.fromPicture(b.picture, mono = kind == IMPORT_MONO, name, b.fit, b.place)
            if (ok) changed(before) else fail(name)
        }
    }
    fun import(uri: Uri, kind: String) = scope.launch {
        val (read, name) = withContext(Dispatchers.IO) { PictureImport.read(ctx, uri) to PictureImport.name(ctx, uri) }
        val picture = read.getOrElse {
            fail(name, it)
            return@launch
        }
        importing = kind
        importName = name
        val purpose = when (kind) {
            IMPORT_COLOR -> PictureIcon.Kind.COLOR
            IMPORT_MONO -> PictureIcon.Kind.MONO
            else -> PictureIcon.Kind.GENERATE
        }
        crop.launch(CropActivity.Request(picture, purpose, editor.genMode(), Store.previewRules().scale * (rule?.scale ?: 1f),
            shaped = colorRule?.shape == ColorShape.SYSTEM))
    }
    val pickImage = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) import(uri, IMPORT_IMAGE) }
    val pickMono = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) import(uri, IMPORT_MONO) }
    val pickColor = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        val d = res.data
        if (res.resultCode != Activity.RESULT_OK || d == null) return@rememberLauncherForActivityResult
        val shape = colorRule?.shape ?: ColorShape.KEEP
        d.getStringExtra(IconPickerActivity.EXTRA_COLOR_FILE)?.let { file ->
            change { editor.setColor(ColorRule(file, shape, "library", d.getStringExtra(IconPickerActivity.EXTRA_NAME).orEmpty())) }
        }
        val pack = d.getStringExtra(IconPickerActivity.EXTRA_PACK)
        val drawable = d.getStringExtra(IconPickerActivity.EXTRA_DRAWABLE)
        if (pack != null && drawable != null) changeLater { editor.colorFromPack(pack, drawable, shape) }
    }
    val pickColorImage = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) import(uri, IMPORT_COLOR) }
    // (A page or the system's file picker that can't be opened says so.)
    fun opening(open: () -> Unit) {
        runCatching(open).onFailure { e -> Failures.show(Failures.Failure(page, "open", { it.getString(R.string.page_open_failed) }, e.said())) }
    }
    fun chooseColor(o: ColorOption) = opening {
        when (o) {
            ColorOption.AUTO -> change { editor.setColor(null) }
            ColorOption.SYSTEM -> change { editor.setColor(ColorRule(null)) }
            ColorOption.LIBRARY -> pickColor.launch(Intent(ctx, IconPickerActivity::class.java)
                .putExtra(IconPickerActivity.EXTRA_MODE, IconPickerActivity.MODE_COLOR)
                .putExtra(IconPickerActivity.EXTRA_TARGET, entry.component.flattenToString()))
            ColorOption.PACK -> pickColor.launch(Intent(ctx, IconPickerActivity::class.java)
                .putExtra(IconPickerActivity.EXTRA_MODE, IconPickerActivity.MODE_PACK)
                .putExtra(IconPickerActivity.EXTRA_TARGET, entry.component.flattenToString()))
            ColorOption.IMAGE -> pickColorImage.launch(PictureImport.TYPES)
        }
    }
    val colorSelected = colorOptionOf(colorRule)
    // What Auto gives now: the first applied library with a colour icon for this app, else the system's icon (read with
    // the rest off the main thread: the libraries' icon lists are files).
    val colorAuto = info?.colorAuto
    val colorOptions = ColorOption.entries.filter {
        when (it) {
            ColorOption.LIBRARY -> Store.config.libraries.any { l -> l.color > 0 } || colorSelected == it
            ColorOption.PACK -> info?.packs == true || colorSelected == it
            else -> true
        }
    }

    fun picker(mode: String) = Intent(ctx, IconPickerActivity::class.java)
        .putExtra(IconPickerActivity.EXTRA_MODE, mode)
        .putExtra(IconPickerActivity.EXTRA_TARGET, entry.component.flattenToString())

    fun choose(o: Option) = opening {
        val s = rule?.scale ?: 1f
        when (o) {
            Option.AUTO -> change { editor.setRule(AppRule(Rules.Kind.AUTO, scale = s)) }
            Option.NATIVE -> change { editor.setRule(AppRule(Rules.Kind.NATIVE, scale = s)) }
            Option.SYSTEM -> change { editor.setRule(AppRule(Rules.Kind.SYSTEM, scale = s)) }
            Option.NONE -> change { editor.setRule(AppRule(Rules.Kind.NONE, scale = s)) }
            Option.GENERATED -> change {
                editor.setRule(AppRule(Rules.Kind.GENERATED, mode = if (rule?.kind == Rules.Kind.GENERATED) rule.mode else null, scale = s))
            }
            Option.LIBRARY -> pickIcon.launch(picker(IconPickerActivity.MODE_LIBRARY))
            Option.PACK -> pickIcon.launch(picker(IconPickerActivity.MODE_PACK))
            Option.BORROW_REDRAW -> pickIcon.launch(picker(IconPickerActivity.MODE_REDRAW))
            Option.IMAGE -> pickImage.launch(PictureImport.TYPES)
            Option.MONO -> pickMono.launch(PictureImport.TYPES)
            Option.BORROW_APP -> pickApp.launch(Intent(ctx, AppsActivity::class.java).putExtra(AppsActivity.EXTRA_PICK, true))
        }
    }

    // Options that can't do anything for this app are hidden rather than shown disabled.
    // Whether a library in use has an icon for it (null: not known yet).
    // (No wish where no library takes any: the community's server may be without them.)
    val wishes by produceState(false, UiPrefs.community) { value = withContext(Dispatchers.IO) { CommunityFeature.takesWishes(ctx) } }
    val inLibrary by produceState<Boolean?>(null, entry.pkg, Store.tick.intValue) {
        value = withContext(Dispatchers.IO) {
            runCatching { Store.config.libraries.any { l -> l.enabled && Store.libraryIcons(l.id).any { it.target?.substringBefore('/') == entry.pkg } } }.getOrNull()
        }
    }
    val options = Option.entries.filter {
        when (it) {
            Option.NATIVE -> info?.native == true || selected == it
            Option.SYSTEM -> info?.system == true || selected == it
            Option.LIBRARY -> Store.config.libraries.any { l -> l.enabled && l.count > 0 } || selected == it
            Option.PACK -> info?.packs == true || selected == it
            Option.BORROW_REDRAW -> info?.redraws == true || selected == it
            else -> true
        }
    }
    val saveKinds = SaveKind.entries.filter {
        when (it) {
            SaveKind.NATIVE -> info?.native == true
            SaveKind.SYSTEM -> info?.system == true
            SaveKind.GENERATED -> true
            SaveKind.CURRENT -> rule?.kind == Rules.Kind.FILE && rule.origin?.kind != Origin.KIND_LIBRARY
        }
    }
    /** Saves this app's glyph of [kind] into the saved library; the snackbar says where (or that it couldn't). */
    fun save(kind: SaveKind) = scope.launch {
        val lib = editor.save(kind, rule, resources.getString(kind.label), savedName)
        if (lib != null) UiTasks.say(held, UiTasks.Message({ it.getString(R.string.added_to_library, lib) }, long = false)) else fail()
    }
    val scaleHeader = stringResource(R.string.scale)
    val scaleLabel = stringResource(R.string.scale)
    val pageDark = isDark()

    // A picture shared for this app: asked once what icon it is to be.
    var asking by rememberSaveable { mutableStateOf(shared != null) }
    // Drag and drop: a picture dropped on the page becomes this app's icon, like "From an image" (its colour icon while
    // that is what the page shows).
    DropTarget(accept = PictureImport::accepts, onDrop = { uri -> import(uri, if (color) IMPORT_COLOR else IMPORT_IMAGE) }) {
    val oplus = remember { Launchers.isOplus(ctx) }
    // One source of the icon, with what it gives.
    val monoRow = @Composable { o: Option, shapes: ListItemShapes ->
        val isSel = o == selected
        val summary = when {
            o == Option.AUTO -> info?.let { if (it.autoPack) stringResource(R.string.launcher_pack) else Labels.source(ctx, it.auto, oplus) }
            !isSel -> null
            o == Option.BORROW_APP || o == Option.BORROW_REDRAW -> remember(rule?.arg) { appLabel(ctx, rule?.arg) }
            o == Option.LIBRARY || o == Option.PACK || o == Option.IMAGE || o == Option.MONO -> rule?.origin?.name
            else -> null
        }
        SegmentedListItem(
            verticalAlignment = listItemAlignment(),
            selected = isSel,
            onClick = {
                changing = false
                choose(o)
            },
            shapes = shapes,
            colors = segmentedColors(),
            // What it gives, before it is chosen; the one chosen as it is.
            leadingContent = {
                OptionPicture(o.icon, when {
                    isSel -> "detail:${entry.activityTarget}:${Store.revision}:$pageDark"
                    o.kind != null -> "option:${o.name}:${entry.activityTarget}:${Store.revision}:$pageDark"
                    else -> null
                }) { size ->
                    if (o == Option.NONE) Previews.drawerIcon(ctx, entry, size)
                    else Previews.forApp(ctx, entry, editor.rulesWith(if (isSel || o.kind == null) rule else AppRule(o.kind, scale = rule?.scale ?: 1f)), size, pageDark).bitmap
                }
            },
            trailingContent = { RadioButton(selected = isSel, onClick = null) },
            supportingContent = summary?.let { { Text(it) } },
        ) { Text(stringResource(if (o == Option.NONE) Labels.original(oplus) else o.label)) }
    }
    val colorRow = @Composable { o: ColorOption, shapes: ListItemShapes ->
        val isSel = o == colorSelected
        val summary = when {
            // (Nothing until it is known, as the Monet options' Auto.)
            o == ColorOption.AUTO -> if (info == null) null else colorAuto?.let { stringResource(R.string.color_from, it) } ?: stringResource(R.string.color_icon_system)
            isSel && colorRule?.label?.isNotEmpty() == true -> colorRule.label
            else -> null
        }
        SegmentedListItem(
            verticalAlignment = listItemAlignment(),
            selected = isSel,
            onClick = {
                changing = false
                chooseColor(o)
            },
            shapes = shapes,
            colors = segmentedColors(),
            leadingContent = {
                OptionPicture(o.icon, when {
                    isSel -> "color:${entry.activityTarget}:${Store.revision}:$pageDark"
                    o == ColorOption.AUTO || o == ColorOption.SYSTEM -> "coloroption:${o.name}:${entry.activityTarget}:${Store.revision}:$pageDark"
                    else -> null
                }) { size ->
                    if (o == ColorOption.SYSTEM) Previews.colorIcon(ctx, entry, mapOf(entry.activityTarget to "-"), size, pageDark)
                    else Previews.colorIcon(ctx, entry, editor.colorsWith(if (isSel) colorRule else null), size, pageDark)
                }
            },
            trailingContent = { RadioButton(selected = isSel, onClick = null) },
            supportingContent = summary?.let { { Text(it) } },
        ) { Text(stringResource(o.label)) }
    }
    val appInfoHeader = stringResource(R.string.section_app_info)
    if (changing) ListSheet(stringResource(R.string.change_icon), { changing = false }) {
        Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
            // (Auto is on the page itself.)
            if (color) (colorOptions - ColorOption.AUTO).let { l -> l.forEachIndexed { i, o -> colorRow(o, ListItemDefaults.segmentedShapes(index = i, count = l.size)) } }
            else (options - Option.AUTO).let { l -> l.forEachIndexed { i, o -> monoRow(o, ListItemDefaults.segmentedShapes(index = i, count = l.size)) } }
        }
    }
    Page(title = entry.label, onBack = nav.back, snackbar = snackbar, failures = page) {
        item(contentType = "look", key = "look") { AppLook(entry, color) }
        group(null, 1, id = "style") { _, shapes ->
            ChoiceRow(
                stringResource(R.string.pack_style), shapes,
                listOf(false to stringResource(R.string.section_mono), true to stringResource(R.string.section_color)), color,
            ) { color = it }
        }

        // How it is now: Auto, and what was chosen in its place; the other sources are asked for.
        val now = if (color) listOf(ColorOption.AUTO, colorSelected).distinct() else listOf(Option.AUTO, selected).distinct()
        group(null, now.size + 1, key = { now.getOrNull(it)?.name ?: "change" }, id = if (color) "color" else "mono") { i, shapes ->
            when (val o = now.getOrNull(i)) {
                is Option -> monoRow(o, shapes)
                is ColorOption -> colorRow(o, shapes)
                else -> NavItem(R.drawable.ic_edit, stringResource(R.string.change_icon), null, shapes) { changing = true }
            }
        }

        val modeEditable = !color && (selected == Option.GENERATED || selected == Option.IMAGE || selected == Option.PACK)
        if (modeEditable) {
            group(null, 1, id = "mode") { _, shapes ->
                val global = selected == Option.GENERATED
                val opts = (if (global) listOf<Pair<GenMode?, String>>(null to stringResource(R.string.mode_default)) else emptyList()) +
                    GenMode.entries.map { it to Labels.genMode(ctx, it) }
                val current = if (global) rule?.mode else rule?.mode ?: Store.config.genMode
                // "Default" says which generation it uses now (the global one from Source order).
                val supporting = if (global && current == null) {
                    stringResource(R.string.labelled_choice, stringResource(R.string.mode_default), Labels.genMode(ctx, Store.config.genMode))
                } else null
                ChoiceRow(stringResource(R.string.section_mode), shapes, opts, current, supporting) { m -> scope.launch { editor.onMode(m) } }
            }
        }

        if (!color) group(scaleHeader, 1) { _, shapes ->
            ScaleItem(rule?.scale ?: 1f, scaleLabel, shapes) { editor.setScale(it) }
        }

        if (color && colorRule?.file != null && !Previews.oneShape()) {
            group(null, 1, id = "color_shape") { _, shapes ->
                ChoiceRow(
                    stringResource(R.string.color_shape), shapes,
                    listOf(ColorShape.KEEP to stringResource(R.string.shape_keep), ColorShape.SYSTEM to stringResource(R.string.shape_system)),
                    colorRule.shape,
                ) { s -> editor.setColor(colorRule.copy(shape = s)) }
            }
        }

        val actions = buildList {
            if (!color) add("save")
            // (No library has it: its author can be asked for one.)
            if (wishes && inLibrary == false) add("wish")
            if (rule != null || colorRule != null) add("reset")
        }
        group(null, actions.size, id = "actions") { i, shapes ->
            if (actions[i] == "wish") NavItem(R.drawable.ic_wand_stars, stringResource(R.string.wish_make), null, shapes) { WishActivity.open(ctx, apps = listOf(entry.pkg)) }
            else if (actions[i] == "save") {
                // With one kind to save, it is saved at once (a dialog with a single choice is a step for nothing);
                // the row says which.
                val only = saveKinds.singleOrNull()
                NavItem(R.drawable.ic_library_add, stringResource(R.string.add_to_library), only?.let { stringResource(it.label) }, shapes) {
                    if (only != null) save(only) else saving = true
                }
            } else {
                // At once, with Undo (m3 snackbar), instead of asking first.
                NavItem(R.drawable.ic_reset_settings, stringResource(R.string.reset_app), null, shapes) {
                    val before = editor.reset()
                    UiTasks.say(held, UiTasks.Message({ it.getString(R.string.app_reset_done, entry.label) }, action = R.string.undo, act = { editor.restore(before) }))
                }
            }
        }
        // The names an icon library's folders and files use (docs/CREATING_LIBRARIES.md): a tap copies one.
        val ids = buildList {
            add(R.string.app_package to entry.pkg)
            if (Apps.targetOf(entry) != entry.pkg) add(R.string.app_entry to entry.component.className)
        }
        group(appInfoHeader, ids.size, id = "ids") { i, shapes ->
            val (label, value) = ids[i]
            SegmentedListItem(
                onClick = {
                    val cm = ctx.getSystemService(android.content.ClipboardManager::class.java)
                    cm?.setPrimaryClip(android.content.ClipData.newPlainText(resources.getString(label), value))
                    // (Android 13 and later confirm a copy themselves.)
                    if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.TIRAMISU) {
                        scope.launch { snackbar.showSnackbar(resources.getString(R.string.copied)) }
                    }
                },
                shapes = shapes,
                colors = segmentedColors(),
                verticalAlignment = listItemAlignment(),
                supportingContent = { Text(value) },
            ) { Text(stringResource(label)) }
        }
    }

    }

    if (asking && shared != null) {
        ChoiceDialog(
            title = stringResource(R.string.set_app_icon),
            options = listOf(IMPORT_IMAGE to stringResource(R.string.opt_image), IMPORT_MONO to stringResource(R.string.opt_mono),
                IMPORT_COLOR to stringResource(R.string.section_color)),
            selected = null,
            confirm = stringResource(R.string.apply),
            onDismiss = { asking = false },
        ) { kind ->
            asking = false
            color = kind == IMPORT_COLOR
            import(shared, kind)
        }
    }
    if (saving) {
        ChoiceDialog(
            title = stringResource(R.string.add_to_library),
            options = saveKinds.map { it to stringResource(it.label) },
            selected = null,
            confirm = stringResource(R.string.add),
            onDismiss = { saving = false },
        ) { kind ->
            saving = false
            save(kind)
        }
    }
}

/**
 * The app's icon in light and in dark mode at once ([color]: its colour icon), each as large as the launcher draws one
 * and on its own mode's list colour: one card.
 */
@Composable
private fun AppLook(entry: AppEntry, color: Boolean) {
    val ctx = LocalContext.current
    val tick = Store.tick.intValue
    val px = LocalResources.current.getDimensionPixelSize(R.dimen.list_icon)
    val revision = remember(tick) { Store.revision }
    Row(Modifier.padding(top = Spacing.Space200).fillMaxWidth().clip(MaterialTheme.shapes.large)) {
        listOf(false, true).forEach { dark ->
            val scheme = remember(dark, UiPrefs.colorMode, UiPrefs.style) { Theming.scheme(ctx, dark, UiPrefs.colorMode, UiPrefs.style) }
            MaterialExpressiveTheme(colorScheme = scheme) {
                Column(
                    Modifier.weight(1f).background(MaterialTheme.colorScheme.surfaceBright).padding(Spacing.Space200).semantics(mergeDescendants = true) {},
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    // (The same pictures as the lists': the "app:" and "color:" keys.)
                    if (color) PreviewImage("color:${entry.activityTarget}:$revision:$dark", Spacing.Space800) {
                        Previews.colorIcon(ctx, entry, Store.colorMap(Store.config, null), px, dark)
                    } else PreviewImage("app:${entry.activityTarget}:$revision:$dark", Spacing.Space800, { Previews.drawerIcon(ctx, entry, px) }) {
                        Previews.forApp(ctx, entry, Store.previewRules(), px, dark).bitmap
                    }
                    Text(
                        stringResource(if (dark) R.string.theme_dark else R.string.theme_light),
                        style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = Spacing.Space100),
                    )
                }
            }
        }
    }
}

/** What a choice gives, drawn as [key] by [draw]; or its [icon], when that is only known once something is picked. */
@Composable
private fun OptionPicture(icon: Int, key: String?, draw: (size: Int) -> Bitmap?) {
    val px = LocalResources.current.getDimensionPixelSize(R.dimen.list_icon)
    Box(Modifier.size(Spacing.Space500), contentAlignment = Alignment.Center) {
        if (key == null) ListIcon(icon) else PreviewImage(key, Spacing.Space500) { draw(px) }
    }
}

private fun optionOf(r: AppRule?): Option = when (r?.kind) {
    null, Rules.Kind.AUTO -> Option.AUTO
    Rules.Kind.NATIVE -> Option.NATIVE
    Rules.Kind.SYSTEM -> Option.SYSTEM
    Rules.Kind.GENERATED -> Option.GENERATED
    Rules.Kind.NONE -> Option.NONE
    Rules.Kind.PKG -> Option.BORROW_APP
    Rules.Kind.REDRAW -> Option.BORROW_REDRAW
    Rules.Kind.FILE -> when (r.origin?.kind) {
        Origin.KIND_LIBRARY -> Option.LIBRARY
        Origin.KIND_IMAGE -> Option.IMAGE
        Origin.KIND_PACK -> Option.PACK
        else -> Option.MONO
    }
}

private fun info(ctx: Context, e: AppEntry): Info {
    val rules = Store.previewRules()
    val source = Resolver.resolve(ctx, e.component, e.info, rules, Store.localFiles).source
    val auto = Sources.auto(ctx, e, rules)
    return Info(
        native = Sources.hasNative(ctx, e),
        system = Resolver.systemRedrawFile(e.pkg, e.component.className) != null,
        auto = auto,
        source = source,
        pack = LauncherPackGlyph.applies(ctx, e, rules, source),
        autoPack = LauncherPackGlyph.applies(ctx, e, rules, auto, ownRule = false),
        packs = IconPacks.list(ctx).isNotEmpty(),
        redraws = Resolver.REDRAW_DIRS.any { dir -> java.io.File(dir).list()?.isNotEmpty() == true },
        colorAuto = Apps.targetOf(e).let { target ->
            val c = Store.config
            c.libraries.firstOrNull { l ->
                l.enabled && l.color > 0 && Store.libraryIcons(l.id).any { it.color && (it.target == target || it.target == e.pkg) }
            }?.name
                // (Else another app's of the same kind, as Store.colorMap gives it: Config.sameKind.)
                ?: Store.standIns(c, setOf(e.pkg), true, emptySet()).firstOrNull { it.target == target || it.target == e.pkg }?.lib?.name
        },
    )
}

private fun appLabel(ctx: Context, arg: String?): String? {
    val pkg = arg?.substringBefore('/') ?: return null
    return runCatching { ctx.packageManager.getApplicationInfo(pkg, 0).loadLabel(ctx.packageManager).toString() }.getOrDefault(pkg)
}

/** Edits one app's rule; image work runs off the main thread. */
private class AppEditor(private val ctx: Context, private val entry: AppEntry) {
    val target = Apps.targetOf(entry)

    /** Sets (or clears, null) this app's colour icon. */
    fun setColor(r: ColorRule?) {
        Store.keepFilesForUndo()
        Store.update { c -> c.copy(colorRules = LinkedHashMap(c.colorRules).apply { if (r == null) remove(target) else put(target, r) }) }
    }

    /** An icon pack's drawable as this app's colour icon. */
    suspend fun colorFromPack(pack: String, drawable: String, shape: ColorShape): Boolean = withContext(Dispatchers.IO) {
        val r = IconPacks.colorRule(ctx, pack, drawable, shape) ?: return@withContext false
        setColor(r)
        true
    }

    /** An image as this app's colour icon: square (centred on transparency), at most 512 px. */
    suspend fun colorFromPicture(picture: Bitmap, shape: ColorShape): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            // Drawn again, as a library's colour icons are.
            val png = Libraries.normalizeColor(picture) ?: return@runCatching false
            setColor(ColorRule(Store.saveColor(png), shape, "image"))
            true
        }.getOrDefault(false)
    }

    fun rule(): AppRule? = Apps.ruleFor(Store.config, entry).second

    fun setRule(r: AppRule?) {
        Store.keepFilesForUndo()
        // An activity rule replaces a package rule for this entry; resetting drops both.
        if (target != entry.pkg && r == null && Store.config.rules[entry.pkg] != null) Store.setRule(entry.pkg, null)
        Store.setRule(target, r)
    }

    /** This app's settings before a reset (Monet icon and colour icon), for Undo. */
    class Before(val rules: Map<String, AppRule?>, val colors: Map<String, ColorRule?>) {
        fun same(o: Before) = rules == o.rules && colors == o.colors
    }

    fun current(): Before = Store.config.let { c ->
        Before(
            mapOf(entry.pkg to c.rules[entry.pkg], target to c.rules[target]),
            mapOf(entry.pkg to c.colorRules[entry.pkg], target to c.colorRules[target]),
        )
    }

    /** What the launcher would draw by with [r] as this app's rule. */
    fun rulesWith(r: AppRule?): Rules = Store.config.let { c ->
        Store.previewRules(c.copy(rules = LinkedHashMap(c.rules).apply {
            keys -= setOf(entry.pkg, target)
            if (r != null) put(target, r)
        }))
    }

    /** The same for its colour icon. */
    fun colorsWith(r: ColorRule?): Map<String, String> = Store.config.let { c ->
        Store.colorMap(c.copy(colorRules = LinkedHashMap(c.colorRules).apply {
            keys -= setOf(entry.pkg, target)
            if (r != null) put(target, r)
        }), null)
    }

    /** Drops this app's rules and colour icons (package and activity); returns what they were, for [restore]. */
    fun reset(): Before {
        val before = current()
        Store.keepFilesForUndo()
        setRule(null)
        Store.update { cfg -> cfg.copy(colorRules = cfg.colorRules - entry.pkg - target) }
        return before
    }

    fun restore(before: Before) {
        Store.keepFilesForUndo()
        Store.update { c ->
            c.copy(
                rules = LinkedHashMap(c.rules).apply { before.rules.forEach { (k, v) -> if (v == null) remove(k) else put(k, v) } },
                colorRules = LinkedHashMap(c.colorRules).apply { before.colors.forEach { (k, v) -> if (v == null) remove(k) else put(k, v) } },
            )
        }
    }

    fun setScale(v: Float) {
        val s = Rules.clampScale(v)
        val r = rule()
        setRule(r?.copy(scale = s) ?: AppRule(Rules.Kind.AUTO, scale = s))
    }

    /**
     * A rule that borrows another app's layer or redraw; the borrowed glyph is also saved into the saved library,
     * matched to this app, so the icon survives the source going away.
     */
    suspend fun borrow(r: AppRule, libraryName: String) {
        setRule(r)
        val arg = r.arg ?: return
        // Background work in these suspend functions catches everything: an exception would escape the page's
        // coroutine scope and end the app (drawing another app's drawable, writing with the disk full...).
        withContext(Dispatchers.IO) {
            runCatching {
                val mask = if (r.kind == Rules.Kind.PKG) Glyphs.borrowedApp(ctx, arg) else Glyphs.borrowedRedraw(arg)
                val source = r.copy(scale = 1f).line()
                if (mask != null) Libraries.save(ctx, libraryName, entry.label + " ← " + sourceLabel(arg), target, mask, source)
            }
        }
    }

    /** Saves a glyph of this app into the saved library; returns the library's name, or null if there is none. */
    suspend fun save(kind: SaveKind, rule: AppRule?, kindLabel: String, libraryName: String): String? = withContext(Dispatchers.IO) {
        runCatching {
            val mode = (if (rule?.kind == Rules.Kind.GENERATED) rule.mode else null) ?: Store.config.genMode
            val mask = when (kind) {
                SaveKind.NATIVE -> Glyphs.mask(ctx, entry, Glyphs.Kind.NATIVE, mode)
                SaveKind.SYSTEM -> Glyphs.mask(ctx, entry, Glyphs.Kind.SYSTEM, mode)
                SaveKind.GENERATED -> Glyphs.mask(ctx, entry, Glyphs.Kind.GENERATED, mode)
                SaveKind.CURRENT -> rule?.arg?.let { id -> Store.mask(id)?.let(Store::png) }
            } ?: return@runCatching null
            Libraries.save(ctx, libraryName, entry.label + " · " + kindLabel, target, mask).name
        }.getOrNull()
    }

    private fun sourceLabel(arg: String): String {
        val pkg = arg.substringBefore('/')
        return runCatching { ctx.packageManager.getApplicationInfo(pkg, 0).loadLabel(ctx.packageManager).toString() }.getOrDefault(pkg)
    }

    suspend fun onMode(mode: GenMode?) {
        val r = rule() ?: return
        when (r.kind) {
            Rules.Kind.GENERATED -> if (r.mode != mode) setRule(r.copy(mode = mode))
            Rules.Kind.FILE -> {
                if (mode == null || mode == r.mode) return
                val id = withContext(Dispatchers.IO) {
                    runCatching { Store.source(r.origin?.src)?.let { MonoGenerator.fromPicture(it, mode) }?.let { Store.saveMask(it) } }.getOrNull()
                } ?: return
                setRule(r.copy(arg = id, mode = mode))
            }
            else -> Unit
        }
    }

    /** How a picture is generated into this app's Monet icon: as its current one from a picture was, else the default. */
    fun genMode(): GenMode {
        val r = rule()
        return (if (r?.kind == Rules.Kind.FILE && r.origin?.kind != Origin.KIND_LIBRARY) r.mode else null) ?: Store.config.genMode
    }

    /**
     * Imports a picture (cropped, named [name] after its file) as a monochrome mask, or generates a mask from it. False
     * if it can't be used.
     */
    suspend fun fromPicture(bmp: Bitmap, mono: Boolean, name: String?, fit: PictureIcon.Fit, place: PictureIcon.Place): Boolean {
        val r = rule()
        val s = r?.scale ?: 1f
        val mode = genMode()
        val newRule = withContext(Dispatchers.IO) {
            runCatching {
                val kind = if (mono) PictureIcon.Kind.MONO else PictureIcon.Kind.GENERATE
                if (mono || fit == PictureIcon.Fit.FILL || place == PictureIcon.Place.FRAMED) {
                    // (No generation mode to change afterwards: a monochrome picture isn't generated by one, and generating
                    // the others again would centre them.)
                    PictureIcon.mask(bmp, kind, mode, fit, place)?.let {
                        AppRule(Rules.Kind.FILE, Store.saveMask(it), null, s, Origin(if (mono) Origin.KIND_MONO else Origin.KIND_IMAGE, name = name))
                    }
                } else {
                    MonoGenerator.fromPicture(bmp, mode)?.let {
                        AppRule(Rules.Kind.FILE, Store.saveMask(it), mode, s, Origin(Origin.KIND_IMAGE, src = Store.saveSource(scaled(bmp)), name = name))
                    }
                }
            }.getOrNull()
        } ?: return false
        setRule(newRule)
        return true
    }

    /** Generates a mask from an icon-pack drawable. */
    suspend fun fromPack(pack: String, drawable: String): Boolean {
        val r = rule()
        val s = r?.scale ?: 1f
        val mode = (if (r?.origin?.kind == Origin.KIND_PACK) r.mode else null) ?: Store.config.genMode
        val newRule = withContext(Dispatchers.IO) { IconPacks.monetRule(ctx, pack, drawable, mode, s) } ?: return false
        setRule(newRule)
        return true
    }

    private fun scaled(b: Bitmap): Bitmap {
        val max = maxOf(b.width, b.height)
        if (max <= SOURCE_SIZE * 2) return b
        val f = SOURCE_SIZE * 2f / max
        return b.scale((b.width * f).toInt().coerceAtLeast(1), (b.height * f).toInt().coerceAtLeast(1))
    }

    companion object {
        private const val SOURCE_SIZE = 256
    }
}

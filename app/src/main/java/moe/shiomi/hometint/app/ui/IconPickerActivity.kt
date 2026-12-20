// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package moe.shiomi.hometint.app.ui

import androidx.compose.material3.FilterChipDefaults
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.DropdownMenuGroup
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenuPopup
import androidx.compose.material3.Icon
import androidx.compose.material3.MenuDefaults
import androidx.compose.ui.res.painterResource
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalResources
import moe.shiomi.hometint.app.data.LibIcon
import moe.shiomi.hometint.app.data.PictureIcon
import moe.shiomi.hometint.app.data.Libraries
import moe.shiomi.hometint.app.data.PictureImport
import moe.shiomi.hometint.core.MonoGenerator
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.AppBarWithSearch
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SearchBarDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberContainedSearchBarState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.graphics.createBitmap
import androidx.core.graphics.drawable.toDrawable
import androidx.core.graphics.scale
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.shiomi.hometint.R
import moe.shiomi.hometint.app.data.IconPacks
import moe.shiomi.hometint.app.data.Previews
import moe.shiomi.hometint.app.data.Store
import moe.shiomi.hometint.app.data.UiTasks
import moe.shiomi.hometint.core.Rules
import moe.shiomi.hometint.core.Resolver

/**
 * Grid of icons to choose from: an imported library (masks), an installed icon pack (coloured icons, turned into a
 * mask by the caller) or the system redraw set (by package). MODE_BROWSE only shows a library.
 */
class IconPickerActivity : ComposeActivity() {
    /** A grid cell; search matches [terms] (the label plus, e.g., the file name behind it). */
    private class Cell(
        val key: String,
        val label: String,
        val suggested: Boolean,
        val result: Intent?,
        val terms: String = label,
        /** Browsing a library: the icon behind the cell, which can be replaced. */
        val replace: Replace? = null,
        val load: () -> Bitmap?,
    )

    /** Library [lib]'s [icon], to be replaced by an image (how: [HOW_GENERATE], [HOW_MONO] or [HOW_COLOR]). */
    private class Replace(val lib: String, val icon: LibIcon)
    private class Groups(val options: List<Pair<String, String>>, val cells: List<Cell>)

    private val mode get() = intent.getStringExtra(EXTRA_MODE) ?: MODE_LIBRARY
    private val target get() = intent.getStringExtra(EXTRA_TARGET)?.let(ComponentName::unflattenFromString)

    @Composable
    override fun Content() {
        val ctx = LocalContext.current
        var group by rememberSaveable { mutableStateOf<String?>(null) }
        val tick = Store.tick.intValue
        val data by produceState<Groups?>(null, group, localeKey(), tick) { value = withContext(Dispatchers.IO) { load(ctx, group) } }
        // Browsing a library: an icon replaced by an image the user picks (Undo in the message).
        val scope = rememberCoroutineScope()
        val snackbar = remember { SnackbarHostState() }
        // The icon being replaced while the picker is open: library, icon (name, file, app, colour) and how, kept across
        // rotation; the outcome and its Undo are held outside the page (UiTasks).
        var pending by rememberSaveable { mutableStateOf<List<String?>?>(null) }
        val held = heldKey("picker")
        HeldMessages(held, snackbar)
        // The picked picture goes through the crop page (CropActivity) first.
        val crop = rememberLauncherForActivityResult(CropActivity.Pick()) { picture ->
            val p = pending
            pending = null
            if (picture == null) return@rememberLauncherForActivityResult
            val lib = p?.getOrNull(0)
            val name = p?.getOrNull(1)
            val file = p?.getOrNull(2)
            val how = p?.getOrNull(5)
            if (p == null || p.size != 6 || lib == null || name == null || file == null || how == null) {
                UiTasks.say(held, UiTasks.Message({ it.getString(R.string.import_failed) }, dismissible = true))
                return@rememberLauncherForActivityResult
            }
            val r = Replace(lib, LibIcon(name, file, p[3], color = p[4] == "1"))
            UiTasks.scope.launch {
                val before = withContext(Dispatchers.IO) { replaceIcon(r, picture.picture, how, picture.fit, picture.place) }
                if (before == null) {
                    UiTasks.say(held, UiTasks.Message({ it.getString(R.string.image_unusable) }, long = false, dismissible = true))
                    return@launch
                }
                UiTasks.say(held, UiTasks.Message({ it.getString(R.string.icon_replaced) }, action = R.string.undo, act = {
                    withContext(Dispatchers.IO) {
                        Store.writeLibrary(r.lib, before)
                        Store.touched()
                    }
                }))
            }
        }
        val pickImage = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri == null) {
                pending = null
                return@rememberLauncherForActivityResult
            }
            val app = ctx.applicationContext
            scope.launch {
                val picture = withContext(Dispatchers.IO) { PictureImport.read(app, uri) }
                if (picture == null) {
                    pending = null
                    UiTasks.say(held, UiTasks.Message({ it.getString(R.string.image_unusable) }, long = false, dismissible = true))
                } else {
                    val how = pending?.getOrNull(5)
                    val kind = when (how) {
                        HOW_COLOR -> PictureIcon.Kind.COLOR
                        HOW_MONO -> PictureIcon.Kind.MONO
                        else -> PictureIcon.Kind.GENERATE
                    }
                    crop.launch(CropActivity.Request(picture, kind, Store.config.genMode, Store.previewRules().scale))
                }
            }
        }
        val onReplace: (Replace, String) -> Unit = { r, how ->
            pending = arrayListOf(r.lib, r.icon.name, r.icon.file, r.icon.target, if (r.icon.color) "1" else "0", how)
            pickImage.launch(PictureImport.TYPES)
        }
        // Browsing one library: its name (the search searches it), rather than what every library is.
        val locale = LocalConfiguration.current.locales[0]
        val browsed = if (mode == MODE_BROWSE) {
            Store.config.libraries.firstOrNull { it.id == intent.getStringExtra(EXTRA_LIBRARY) }?.title(locale)
        } else null
        val title = browsed ?: stringResource(
            when (mode) {
                MODE_PACK -> R.string.opt_pack
                MODE_COLOR -> R.string.section_color
                MODE_REDRAW -> R.string.source_borrow_redraw
                else -> R.string.stage_library
            },
        )
        val text = rememberTextFieldState()
        val searchState = rememberContainedSearchBarState()
        SearchShortcutEffect(searchState)
        UndoShortcutEffect(snackbar)
        val scrollBehavior = SearchBarDefaults.enterAlwaysSearchBarScrollBehavior()
        val (colors, expandedColors) = searchBarColors(searchState)
        val inputField = @Composable {
            SearchBarDefaults.InputField(
                textFieldState = text,
                searchBarState = searchState,
                colors = colors.searchBarColors.inputFieldColors,
                onSearch = { scope.launch { searchState.animateToCollapsed() } },
                placeholder = { Text(title, modifier = Modifier.clearAndSetSemantics {}) },
                leadingIcon = { SearchLeading(searchState) },
                trailingIcon = searchTrailing(text),
            )
        }
        val loading = stringResource(R.string.loading)
        ActivityTitle(title)
        Box {
        Scaffold(
            modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
            containerColor = pageColor(),
            snackbarHost = { SnackbarHost(snackbar) },
            topBar = {
                AppBarWithSearch(
                    state = searchState,
                    inputField = inputField,
                    colors = colors,
                    scrollBehavior = scrollBehavior,
                    navigationIcon = { BackButton(onBack = { finish() }) },
                )
                ExpandedSearch(state = searchState, inputField = inputField, colors = expandedColors) {
                    val q = text.text.toString().trim()
                    val cells = if (q.isEmpty()) emptyList() else data?.cells.orEmpty().filter { it.terms.contains(q, true) }
                    if (q.isNotEmpty() && data != null && cells.isEmpty()) NoResults(stringResource(R.string.no_matching_icons))
                    else LazyVerticalGrid(
                        columns = GridCells.Adaptive(CELL),
                        contentPadding = PaddingValues(horizontal = windowMargin(), vertical = Spacing.Space100),
                    ) { cells(cells, suggestedHeaders = false, onReplace) }
                }
            },
        ) { padding ->
            val d = data
            if (d == null) {
                Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                    LoadingIndicator(Modifier.semantics { contentDescription = loading })
                }
                return@Scaffold
            }
            val gridState = rememberLazyGridState()
            LazyVerticalGrid(columns = GridCells.Adaptive(CELL), state = gridState, contentPadding = listPadding(padding),
                modifier = Modifier.scrollbar(gridState)) {
                if (d.options.size > 1) {
                    item(span = { GridItemSpan(maxLineSpan) }, contentType = "chips") {
                        val selected = group ?: d.options.first().first
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(Spacing.Space100)) {
                            items(d.options) { (key, label) ->
                                FilterChip(shapes = FilterChipDefaults.shapes(), selected = key == selected, onClick = { group = key }, label = { ChipLabel(label) },
                                    leadingIcon = filterCheck(key == selected))
                            }
                        }
                    }
                }
                cells(d.cells, suggestedHeaders = true, onReplace)
            }
        }
        StatusBarProtection()
        }
    }

    private fun LazyGridScope.cells(all: List<Cell>, suggestedHeaders: Boolean, onReplace: (Replace, String) -> Unit) {
        val suggested = all.filter { it.suggested }
        val rest = all.filter { !it.suggested }
        fun section(header: Int?, list: List<Cell>) {
            if (list.isEmpty()) return
            if (header != null) item(span = { GridItemSpan(maxLineSpan) }, contentType = "header") { GroupHeader(stringResource(header)) }
            // Libraries and icon packs often use one image for several apps, so the image key alone repeats (the
            // grid throws on a repeated key): the section and position make it unique.
            items(list.size, key = { "$header:$it:${list[it].key}" }, contentType = { "icon" }) { i -> IconCell(list[i], onReplace) }
        }
        if (suggestedHeaders && suggested.isNotEmpty()) {
            section(R.string.suggested, suggested)
            section(R.string.all_icons, rest)
        } else {
            section(null, suggested + rest)
        }
    }

    @Composable
    private fun IconCell(c: Cell, onReplace: (Replace, String) -> Unit) {
        // Browsing a library, a tap opens what can be done to the icon (m3 menus: actions on the item).
        var menu by remember { mutableStateOf(false) }
        Box {
        Column(
            Modifier
                .fillMaxWidth()
                .clip(MaterialTheme.shapes.medium)
                .then(
                    when {
                        c.result != null -> Modifier.clickable(role = Role.Button) { pick(c) }
                        c.replace != null -> Modifier.clickable(role = Role.Button) { menu = true }
                        else -> Modifier
                    },
                )
                .padding(vertical = Spacing.Space100),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            PreviewImage(c.key + ":" + Store.revision, Spacing.Space700, task = c.load)
            Text(
                c.label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.MiddleEllipsis,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = Spacing.Space50, start = Spacing.Space50, end = Spacing.Space50),
            )
        }
        val r = c.replace
        // The Expressive menu, as the library and icon pack rows have (DropdownMenuPopup + DropdownMenuGroup +
        // position-shaped items, each with its icon): every choice opens the file picker for an image.
        if (r != null) DropdownMenuPopup(expanded = menu, onDismissRequest = { menu = false }) {
            val options = if (r.icon.color) listOf(HOW_COLOR to R.string.replace_with_image)
            else listOf(HOW_GENERATE to R.string.opt_image, HOW_MONO to R.string.opt_mono)
            DropdownMenuGroup(shapes = MenuDefaults.groupShape(0, 1)) {
                options.forEachIndexed { index, (how, label) ->
                    DropdownMenuItem(
                        onClick = {
                            menu = false
                            onReplace(r, how)
                        },
                        text = { Text(stringResource(label)) },
                        leadingIcon = { Icon(painterResource(R.drawable.ic_file_open), contentDescription = null) },
                        shape = MenuDefaults.itemShape(index, options.size).shape,
                    )
                }
            }
        }
        }
    }

    /**
     * Replaces [r]'s icon in its library by [picture] (cropped, drawn again: a colour icon, a Monet icon generated from
     * it, or a monochrome picture taken as one); the library's icons before, for Undo, or null if the picture couldn't
     * be used.
     */
    private fun replaceIcon(r: Replace, picture: android.graphics.Bitmap, how: String, fit: PictureIcon.Fit, place: PictureIcon.Place): List<LibIcon>? = runCatching {
        val id = when (how) {
            HOW_COLOR -> Libraries.normalizeColor(picture)?.let(Store::saveColor)
            else -> PictureIcon.mask(picture, if (how == HOW_MONO) PictureIcon.Kind.MONO else PictureIcon.Kind.GENERATE, Store.config.genMode, fit, place)
                ?.let { Store.saveMask(it) }
        } ?: return null
        Store.keepFilesForUndo()
        val before = Store.editLibrary(r.lib) { icons ->
            val i = icons.indexOfFirst { it.file == r.icon.file && it.name == r.icon.name && it.target == r.icon.target && it.color == r.icon.color }
            // (The stored entry, with everything it holds: [r] may only name it, as kept across a rotation.)
            if (i < 0) null else icons.toMutableList().also { it[i] = icons[i].copy(file = id) }
        } ?: return null
        Store.touched()
        before
    }.onFailure { android.util.Log.w("HomeTint", "replacing an icon failed", it) }.getOrNull()

    private fun pick(c: Cell) {
        setResult(RESULT_OK, c.result)
        finish()
    }

    private fun suggestedFor(t: String?): Boolean {
        val cn = target ?: return false
        return t == cn.packageName || t == cn.packageName + "/" + cn.className
    }

    private fun load(ctx: Context, selected: String?): Groups {
        val size = ctx.resources.getDimensionPixelSize(R.dimen.grid_icon)
        return when (mode) {
            MODE_PACK -> {
                val packs = IconPacks.list(ctx)
                val pkg = selected?.takeIf { s -> packs.any { it.pkg == s } } ?: packs.firstOrNull()?.pkg
                    ?: return Groups(emptyList(), emptyList())
                val cn = target
                // An icon mapped to an installed app is named after it ("Phone", not app_phone); search finds both.
                // Labels only for installed launcher apps: packs map thousands of components.
                // The activity's own label first (on ColorOS the dialer and contacts share one package), else the app's.
                val pm = ctx.packageManager
                val launchers = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
                val byActivity = launchers.associateBy { it.activityInfo.packageName + "/" + it.activityInfo.name }
                val byPackage = launchers.associateBy { it.activityInfo.packageName }
                val labels = HashMap<String, String>()
                fun appLabel(item: IconPacks.Item): String? {
                    val targets = item.components.map { Rules.normalizeTarget(it.removePrefix("ComponentInfo{").removeSuffix("}")) }
                    val ri = targets.firstNotNullOfOrNull { byActivity[it] }
                        ?: targets.firstNotNullOfOrNull { byPackage[it.substringBefore('/')] } ?: return null
                    val key = ri.activityInfo.packageName + "/" + ri.activityInfo.name
                    return labels.getOrPut(key) { ri.loadLabel(pm).toString() }
                }
                fun picture(drawable: String) = IconPacks.drawable(ctx, pkg, drawable)?.let { d ->
                    createBitmap(size, size).also { b ->
                        d.setBounds(0, 0, size, size)
                        d.draw(Canvas(b))
                    }
                }
                val items = runCatching { IconPacks.items(ctx, pkg) }.getOrElse { emptyList() }
                val cells = items.mapTo(ArrayList()) { item ->
                    val label = appLabel(item) ?: item.drawable
                    Cell("pack:$pkg:${item.drawable}", label, cn != null && IconPacks.matches(item, cn.packageName, cn.className),
                        Intent().putExtra(EXTRA_PACK, pkg).putExtra(EXTRA_DRAWABLE, item.drawable), terms = label + " " + item.drawable) {
                        picture(item.drawable)
                    }
                }
                // Then the icons the pack lists to pick by hand (drawable.xml) that it names for no app.
                val listed = items.mapTo(HashSet()) { it.drawable }
                for (p in IconPacks.pickable(ctx, pkg)) {
                    if (!listed.add(p.drawable)) continue
                    val label = p.name ?: p.drawable
                    cells += Cell("pack:$pkg:${p.drawable}", label, false, Intent().putExtra(EXTRA_PACK, pkg).putExtra(EXTRA_DRAWABLE, p.drawable),
                        terms = label + " " + p.drawable + " " + p.category) { picture(p.drawable) }
                }
                Groups(packs.map { it.pkg to it.label }, cells)
            }
            MODE_REDRAW -> {
                val pkgs = LinkedHashSet<String>()
                for (dir in Resolver.REDRAW_DIRS) File(dir).listFiles()?.forEach { f -> if (File(f, "monochrome.png").isFile) pkgs += f.name }
                if (pkgs.isEmpty()) {
                    ctx.packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
                        .forEach { if (Resolver.systemRedrawFile(it.activityInfo.packageName, null) != null) pkgs += it.activityInfo.packageName }
                }
                val pm = ctx.packageManager
                val cells = pkgs.sorted().map { pkg ->
                    val label = runCatching { pm.getApplicationInfo(pkg, 0).loadLabel(pm).toString() }.getOrDefault(pkg)
                    Cell("redraw:$pkg", label, pkg == target?.packageName, Intent().putExtra(EXTRA_PKG, pkg)) {
                        Resolver.systemRedrawFile(pkg, null)?.let(Resolver::redrawBitmap)?.let {
                            Previews.themed(ctx, it.toDrawable(ctx.resources), size)
                        }
                    }
                }
                Groups(emptyList(), cells)
            }
            else -> {
                val only = intent.getStringExtra(EXTRA_LIBRARY)
                val libs = Store.config.libraries.filter {
                    (only == null || it.id == only) && when (mode) {
                        MODE_COLOR -> it.color > 0
                        MODE_BROWSE -> true
                        else -> it.count > 0
                    }
                }
                val lib = libs.firstOrNull { it.id == selected } ?: libs.firstOrNull() ?: return Groups(emptyList(), emptyList())
                // A matched icon is named after its app ("Phone", not com.google.android.dialer); search finds both.
                val pm = ctx.packageManager
                val locale = ctx.resources.configuration.locales[0]
                val appLabels = HashMap<String, String?>()
                fun appLabel(target: String?): String? = target?.substringBefore('/')?.let { p ->
                    appLabels.getOrPut(p) { runCatching { pm.getApplicationInfo(p, 0).loadLabel(pm).toString() }.getOrNull() }
                }
                // Colour mode: the colour icons; Monet mode: the Monet icons; browsing: both.
                val icons = Store.libraryIcons(lib.id).filter {
                    when (mode) {
                        MODE_COLOR -> it.color
                        MODE_BROWSE -> true
                        else -> !it.color
                    }
                }
                val cells = icons.map { icon ->
                    val res = when (mode) {
                        MODE_BROWSE -> null
                        MODE_COLOR -> Intent().putExtra(EXTRA_COLOR_FILE, icon.file).putExtra(EXTRA_NAME, lib.name)
                        else -> Intent().putExtra(EXTRA_FILE, icon.file).putExtra(EXTRA_NAME, icon.name).putExtra(EXTRA_LIBRARY, lib.id)
                    }
                    val label = appLabel(icon.target) ?: icon.name
                    Cell("lib:${icon.file}", label, suggestedFor(icon.target), res, terms = label + " " + icon.name,
                        replace = if (mode == MODE_BROWSE) Replace(lib.id, icon) else null) {
                        if (icon.color) Store.color(icon.file)?.scale(size, size)
                        else Store.mask(icon.file)?.let { Previews.themed(ctx, it.toDrawable(ctx.resources), size) }
                    }
                }
                Groups(libs.map { it.id to it.title(locale) }, cells)
            }
        }
    }

    companion object {
        private const val HOW_GENERATE = "generate"
        private const val HOW_MONO = "mono"
        private const val HOW_COLOR = "color"

        /** Minimum grid cell: the 56 dp icon (space700) with space150 on each side. */
        private val CELL = Spacing.Space700 + Spacing.Space150 * 2
        const val EXTRA_MODE = "mode"
        const val EXTRA_TARGET = "target"
        const val EXTRA_LIBRARY = "library"
        const val EXTRA_FILE = "file"
        const val EXTRA_NAME = "name"
        const val EXTRA_PACK = "pack"
        const val EXTRA_DRAWABLE = "drawable"
        const val EXTRA_PKG = "pkg"
        const val MODE_LIBRARY = "library"
        const val MODE_BROWSE = "browse"
        /** A colour icon from the libraries (result: [EXTRA_COLOR_FILE], [EXTRA_NAME] = the library's name). */
        const val MODE_COLOR = "color"
        const val EXTRA_COLOR_FILE = "color_file"
        const val MODE_PACK = "pack"
        const val MODE_REDRAW = "redraw"
    }
}

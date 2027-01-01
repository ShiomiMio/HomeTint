// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package moe.shiomi.hometint.app.ui

import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import moe.shiomi.hometint.app.data.LibIcon
import moe.shiomi.hometint.app.data.Libraries
import moe.shiomi.hometint.app.data.LibraryRef
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toDrawable
import androidx.core.graphics.scale
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import moe.shiomi.hometint.R
import moe.shiomi.hometint.app.data.Apps
import moe.shiomi.hometint.app.data.IconPacks
import moe.shiomi.hometint.app.data.Previews
import moe.shiomi.hometint.app.data.Store
import moe.shiomi.hometint.app.data.UiTasks
import moe.shiomi.hometint.core.Rules
import moe.shiomi.hometint.core.Resolver

/**
 * Grid of icons to choose from: an imported library (masks), an installed icon pack (coloured icons, turned into a
 * mask by the caller) or the system redraw set (by package). MODE_BROWSE only shows a library. Of the libraries, the app's own
 * icons are suggested from all of them at once.
 */
class IconPickerActivity : ComposeActivity() {
    /** A grid cell; [key] names what its picture is made from; search matches [terms] (the label plus, e.g., the file name behind it). */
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

    /** Library [lib]'s [icon], to be replaced by a picture. */
    private class Replace(val lib: String, val icon: LibIcon)

    /** [around]: what else the cells' pictures depend on (Previews.surroundings). */
    private class Groups(val options: List<Pair<String, String>>, val cells: List<Cell>, val around: String = "")

    private val mode get() = intent.getStringExtra(EXTRA_MODE) ?: MODE_LIBRARY
    private val target get() = intent.getStringExtra(EXTRA_TARGET)?.let(ComponentName::unflattenFromString)

    @Composable
    override fun Content() {
        val ctx = LocalContext.current
        var group by rememberSaveable { mutableStateOf<String?>(null) }
        val tick = Store.tick.intValue
        val data by produceState<Groups?>(null, group, localeKey(), tick) { value = withContext(Dispatchers.IO) { load(ctx, group) } }
        // What the cells are found by as it is typed in pinyin (the plain search works until it is read).
        val keys = rememberSearchKeys(remember(data) { data?.cells?.map { it.terms } })
        val keyboard = LocalSoftwareKeyboardController.current
        // Browsing a library: an icon replaced by an image the user picks (Undo in the message).
        val snackbar = remember { SnackbarHostState() }
        // (The outcome and its Undo are held outside the page: UiTasks.)
        val held = heldKey(PAGE)
        HeldMessages(held, snackbar)
        val replacer = rememberIconReplacer(PAGE, held)
        val onReplace: (Replace, ReplaceHow) -> Unit = { r, how -> replacer(r.lib, r.icon, how) }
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
                // (What was found stays: the page under the search shows everything again.)
                onSearch = { keyboard?.hide() },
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
                    val cells = if (q.isEmpty()) emptyList() else data?.cells.orEmpty().filter { it.terms.contains(q, true) || keys?.get(it.terms)?.has(q) == true }
                    if (q.isNotEmpty() && data != null && keys != null && cells.isEmpty()) NoResults(stringResource(R.string.no_matching_icons))
                    else LazyVerticalGrid(
                        columns = GridCells.Adaptive(CELL),
                        contentPadding = PaddingValues(horizontal = windowMargin(), vertical = Spacing.Space100),
                    ) { cells(cells, data?.around.orEmpty(), suggestedHeaders = false, onReplace) }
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
                failures(PAGE)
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
                // (A source whose icons can't be read, or that has none.)
                if (d.cells.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }, contentType = "empty") {
                    EmptyState(stringResource(R.string.no_matching_icons), R.drawable.ic_search_off)
                }
                cells(d.cells, d.around, suggestedHeaders = true, onReplace)
            }
        }
        StatusBarProtection()
        }
    }

    private fun LazyGridScope.cells(all: List<Cell>, around: String, suggestedHeaders: Boolean, onReplace: (Replace, ReplaceHow) -> Unit) {
        val suggested = all.filter { it.suggested }
        val rest = all.filter { !it.suggested }
        fun section(header: Int?, list: List<Cell>) {
            if (list.isEmpty()) return
            if (header != null) item(span = { GridItemSpan(maxLineSpan) }, contentType = "header") { GroupHeader(stringResource(header)) }
            // Libraries and icon packs often use one image for several apps, so the image key alone repeats (the
            // grid throws on a repeated key): the section and position make it unique.
            items(list.size, key = { "$header:$it:${list[it].key}" }, contentType = { "icon" }) { i -> IconCell(list[i], around, onReplace) }
        }
        if (suggestedHeaders && suggested.isNotEmpty()) {
            section(R.string.suggested, suggested)
            section(R.string.all_icons, rest)
        } else {
            section(null, suggested + rest)
        }
    }

    @Composable
    private fun IconCell(c: Cell, around: String, onReplace: (Replace, ReplaceHow) -> Unit) {
        val ctx = LocalContext.current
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
            PreviewImage(c.key + ":" + around, Spacing.Space700, current = { Previews.surroundings(ctx) == around }, task = c.load)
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
        if (r != null) ReplaceMenu(r.icon, menu, { menu = false }) { onReplace(r, it) }
        }
    }

    private fun pick(c: Cell) {
        setResult(RESULT_OK, c.result)
        finish()
    }

    private fun suggestedFor(t: String?): Boolean {
        val cn = target ?: return false
        return t == cn.packageName || t == cn.packageName + "/" + cn.className
    }

    /** What library [lib] has for the app as one of a kind of system app, when it has no icon of its own (Store.standIns). */
    private fun standIn(lib: LibraryRef): LibIcon? {
        val cn = target ?: return null
        val all = Store.standInsOf(lib, mode == MODE_COLOR)
        return all[cn.packageName + "/" + cn.className] ?: all[cn.packageName]
    }

    private fun load(ctx: Context, selected: String?): Groups {
        val size = ctx.resources.getDimensionPixelSize(R.dimen.grid_icon)
        val around = Previews.surroundings(ctx)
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
                fun picture(drawable: String) = IconPacks.drawable(ctx, pkg, drawable)?.let { IconPacks.drawn(it, size) }
                val items = runCatching { IconPacks.items(ctx, pkg) }.getOrElse { emptyList() }
                // (The pack as it is installed: an update may draw an icon anew under its old name.)
                val pack = "pack:$pkg:${Apps.place(ctx, pkg)}"
                val cells = items.mapTo(ArrayList()) { item ->
                    val label = appLabel(item) ?: item.drawable
                    Cell("$pack:${item.drawable}", label, cn != null && IconPacks.matches(item, cn.packageName, cn.className),
                        Intent().putExtra(EXTRA_PACK, pkg).putExtra(EXTRA_DRAWABLE, item.drawable), terms = label + " " + item.drawable) {
                        picture(item.drawable)
                    }
                }
                // Then the icons the pack lists to pick by hand (drawable.xml) that it names for no app.
                val listed = items.mapTo(HashSet()) { it.drawable }
                for (p in IconPacks.pickable(ctx, pkg)) {
                    if (!listed.add(p.drawable)) continue
                    val label = p.name ?: p.drawable
                    cells += Cell("$pack:${p.drawable}", label, false, Intent().putExtra(EXTRA_PACK, pkg).putExtra(EXTRA_DRAWABLE, p.drawable),
                        terms = label + " " + p.drawable + " " + p.category) { picture(p.drawable) }
                }
                Groups(packs.map { it.pkg to it.label }, cells, around)
            }
            MODE_REDRAW -> {
                val pkgs = LinkedHashSet<String>()
                for (dir in Resolver.REDRAW_DIRS) File(dir).listFiles()?.forEach { f -> if (File(f, "monochrome.png").isFile) pkgs += f.name }
                if (pkgs.isEmpty()) {
                    ctx.packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
                        .forEach { if (Resolver.systemRedrawFile(it.activityInfo.packageName, null) != null) pkgs += it.activityInfo.packageName }
                }
                val here = AppNames.here(ctx)
                val cells = pkgs.sorted().map { pkg ->
                    val label = pkg.takeIf(here::contains)?.let { AppNames.read(ctx, it) } ?: pkg
                    Cell("redraw:$pkg:${Resolver.redrawStamp(pkg, null)}", label, pkg == target?.packageName, Intent().putExtra(EXTRA_PKG, pkg)) {
                        Resolver.systemRedrawFile(pkg, null)?.let(Resolver::redrawBitmap)?.let {
                            Previews.themed(ctx, it.toDrawable(ctx.resources), size)
                        }
                    }
                }
                Groups(emptyList(), cells, around)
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
                val locale = ctx.resources.configuration.locales[0]
                val here = AppNames.here(ctx)
                fun appLabel(target: String?): String? = target?.substringBefore('/')?.takeIf(here::contains)?.let { AppNames.read(ctx, it) }
                fun cell(from: LibraryRef, icon: LibIcon, suggested: Boolean): Cell {
                    val res = when (mode) {
                        MODE_BROWSE -> null
                        MODE_COLOR -> Intent().putExtra(EXTRA_COLOR_FILE, icon.file).putExtra(EXTRA_NAME, from.name).putExtra(EXTRA_LIBRARY, from.id)
                        else -> Intent().putExtra(EXTRA_FILE, icon.file).putExtra(EXTRA_NAME, icon.name).putExtra(EXTRA_LIBRARY, from.id)
                    }
                    val name = appLabel(icon.target) ?: shownName(icon.name)
                    // (One suggested is this app's in any case: it says which library it is from, and is found by both.)
                    val label = if (suggested) from.title(locale) else name
                    return Cell("lib:${icon.file}", label, suggested, res, terms = (if (suggested) "$label " else "") + name + " " + icon.name,
                        replace = if (mode == MODE_BROWSE) Replace(from.id, icon) else null) {
                        if (icon.color) Store.color(icon.file)?.scale(size, size)
                        else Store.mask(icon.file)?.let { Previews.themed(ctx, it.toDrawable(ctx.resources), size) }
                    }
                }
                // Colour mode: the colour icons; Monet mode: the Monet icons; browsing: both, colour ones first.
                val all = Store.libraryIcons(lib.id)
                val icons = (if (mode == MODE_BROWSE) Libraries.hereFirst(ctx, all) { it.target } else all).filter {
                    when (mode) {
                        MODE_COLOR -> it.color
                        MODE_BROWSE -> true
                        else -> !it.color
                    }
                }.sortedByDescending { it.color }
                // This app's icons from every library first, whichever one is open; then the other icons of that one.
                val suggested = if (mode == MODE_BROWSE) emptyList() else suggestedIcons(libs, mode == MODE_COLOR, Store::libraryIcons, ::standIn) { suggestedFor(it) }
                val cells = suggested.map { (from, icon) -> cell(from, icon, suggested = true) } +
                    icons.filter { mode == MODE_BROWSE || !suggestedFor(it.target) }.map { cell(lib, it, suggested = false) }
                Groups(libs.map { it.id to it.title(locale) }, cells, around)
            }
        }
    }

    companion object {
        /** The page's failures and held messages. */
        private const val PAGE = "picker"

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
        /** A colour icon from the libraries (result: [EXTRA_COLOR_FILE], [EXTRA_NAME] and [EXTRA_LIBRARY] = the library's name and id). */
        const val MODE_COLOR = "color"
        const val EXTRA_COLOR_FILE = "color_file"
        const val MODE_PACK = "pack"
        const val MODE_REDRAW = "redraw"
    }
}

/**
 * The [color] (else Monet) icons of [libs] (each one's by [icons]) for an app ([mine]: whether a target is it), each with its
 * library, before them the one a library has for its kind of system app ([standIn]); a picture several of them have only
 * once, from the first.
 */
internal fun suggestedIcons(
    libs: List<LibraryRef>, color: Boolean, icons: (String) -> List<LibIcon>, standIn: (LibraryRef) -> LibIcon? = { null }, mine: (String?) -> Boolean,
): List<Pair<LibraryRef, LibIcon>> =
    libs.flatMap { lib -> (listOfNotNull(standIn(lib)) + icons(lib.id).filter { it.color == color && mine(it.target) }).map { lib to it } }
        .distinctBy { (_, icon) -> icon.file }

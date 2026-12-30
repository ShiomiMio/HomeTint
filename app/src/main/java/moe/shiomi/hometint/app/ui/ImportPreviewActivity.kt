// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package moe.shiomi.hometint.app.ui

import androidx.compose.material3.MaterialTheme
import androidx.core.net.toUri
import moe.shiomi.hometint.app.data.Covers
import androidx.compose.ui.platform.LocalConfiguration
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.SmallExtendedFloatingActionButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toDrawable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import moe.shiomi.hometint.R
import moe.shiomi.hometint.app.CommunityFeature
import moe.shiomi.hometint.app.data.Community
import moe.shiomi.hometint.app.data.Libraries
import moe.shiomi.hometint.app.data.LibraryMaker
import moe.shiomi.hometint.app.data.Store
import moe.shiomi.hometint.core.MonoGenerator
import moe.shiomi.hometint.app.data.Previews
import moe.shiomi.hometint.format.Safe
import moe.shiomi.hometint.format.Versions
import moe.shiomi.hometint.format.bestEffort

/**
 * A library zip before it is installed: its info, how many apps here it covers, and every icon (Monet icons drawn
 * in the theme's colours, colour icons as they are). Nothing is stored until Install. A Huawei / Honor theme is shown
 * as the library its icons make, with what to make of them (Monet icons generated from them, the colour icons, both).
 */
class ImportPreviewActivity : ComposeActivity() {
    private var installing = false

    /**
     * This preview's own copy of the zip (Inspections), by a key kept across rotation: two previews of the same file
     * each have theirs, so closing one leaves the other's alone.
     */
    private lateinit var token: String

    override fun onCreate(savedInstanceState: android.os.Bundle?) {
        token = savedInstanceState?.getString(KEY_TOKEN) ?: java.util.UUID.randomUUID().toString()
        super.onCreate(savedInstanceState)
    }

    override fun onSaveInstanceState(outState: android.os.Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(KEY_TOKEN, token)
    }

    @Composable
    override fun Content() {
        val uri = intent.data
        if (uri == null) {
            finish()
            return
        }
        NamesIcons {
            ImportPreviewScreen(ActivityNav(this), uri, intent.getStringExtra(EXTRA_NAME).orEmpty(), intent.getStringExtra(EXTRA_COMMUNITY),
                intent.getStringExtra(EXTRA_OWNER), intent.getStringExtra(EXTRA_OWNER_NAME), intent.getStringExtra(EXTRA_OWNER_AVATAR), token) {
                installing = true
                finish()
            }
        }
    }

    override fun onDestroy() {
        // Left without installing: this preview's copy in the cache goes (a rotation keeps it for the next instance).
        if (isFinishing && !installing) inspections.drop(token)
        super.onDestroy()
    }

    companion object {
        private const val KEY_TOKEN = "inspection"
        const val EXTRA_NAME = "name"
        private const val EXTRA_COMMUNITY = "community"
        const val EXTRA_OWNER = "owner"
        private const val EXTRA_OWNER_NAME = "owner_name"
        private const val EXTRA_OWNER_AVATAR = "owner_avatar"

        /**
         * [community]: the community catalog entry the zip was downloaded for; [owner] who uploaded it (a GitHub user
         * name), shown as [ownerName] with their picture [ownerAvatar] (its id at the current source).
         */
        fun open(ctx: Context, uri: Uri, fallbackName: String, community: String? = null, owner: String? = null, ownerName: String? = null,
                 ownerAvatar: String? = null) =
            ctx.startActivity(intent(ctx, uri, fallbackName, community, owner, ownerName, ownerAvatar))

        fun intent(ctx: Context, uri: Uri, fallbackName: String, community: String? = null, owner: String? = null, ownerName: String? = null,
                   ownerAvatar: String? = null): Intent =
            Intent(ctx, ImportPreviewActivity::class.java).setData(uri).putExtra(EXTRA_NAME, fallbackName)
                .putExtra(EXTRA_COMMUNITY, community).putExtra(EXTRA_OWNER, owner).putExtra(EXTRA_OWNER_NAME, ownerName)
                .putExtra(EXTRA_OWNER_AVATAR, ownerAvatar)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
}

/**
 * Inspected zips by the preview that holds each (its token, kept across rotation), so a rotation doesn't copy and
 * read the zip again. Each preview owns its copy: closing it deletes that copy only. (Held here, an inspection keeps
 * its copy out of the cache's clean-up of old ones, Libraries.cleanIncoming, however long the preview stays open.)
 */
private val inspections = HeldByPage(Libraries::discard)

/**
 * What pages read from files, by the page's token. Reading may take many seconds (a large theme): one page's holds up
 * neither another's nor the main thread that closes the page, and what was read for a page closed meanwhile is
 * [discard]ed as soon as it is there.
 */
internal class HeldByPage<T : Any>(private val discard: (T) -> Unit) {
    /** One page's: locked while it is read (the page made anew by a rotation waits for it). */
    private class Slot<T> {
        var value: T? = null
    }

    private val slots = HashMap<String, Slot<T>>()

    /** What page [token] holds, else what [read] gives, held from now on. (A failure isn't: the page tries again.) */
    fun get(token: String, read: () -> T): T {
        val slot = synchronized(slots) { slots.getOrPut(token) { Slot() } }
        synchronized(slot) {
            synchronized(slots) { slot.value }?.let { return it }
            val v = read()
            val open = synchronized(slots) {
                slot.value = v
                slots[token] === slot
            }
            if (!open) discard(v)
            return v
        }
    }

    /** Page [token] was closed. */
    fun drop(token: String) {
        synchronized(slots) { slots.remove(token)?.value }?.let(discard)
    }

    /** Handed on: whoever has it now discards it (install, when it is done). */
    fun take(token: String) {
        val _ = synchronized(slots) { slots.remove(token) }
    }
}

/** An inspected zip, and its icons in the order they are shown: those for apps on this phone first. */
private class Opened(val result: Result<Libraries.Inspection>, val mono: List<Libraries.Entry>, val color: List<Libraries.Entry>)

@Composable
internal fun ImportPreviewScreen(nav: Nav, uri: Uri, fallbackName: String, community: String?, owner: String? = null, ownerName: String? = null,
                        ownerAvatar: String? = null, token: String, installed: () -> Unit) {
    val ctx = LocalContext.current
    val resources = LocalResources.current
    val opened by produceState<Opened?>(null, uri, token) {
        value = withContext(Dispatchers.IO) {
            val r = runCatching { inspections.get(token) { Libraries.inspect(ctx.applicationContext, uri, fallbackName) } }
                .onFailure { if (it !is Libraries.NoIconsException) Log.w("HomeTint", "import: zip refused", it) }
            val i = r.getOrNull()
            Opened(r, Libraries.hereFirst(ctx, i?.mono.orEmpty()) { it.target }, Libraries.hereFirst(ctx, i?.color.orEmpty()) { it.target })
        }
    }
    val result = opened?.result
    val s = result?.getOrNull()
    val locale = LocalConfiguration.current.locales[0]
    val busy = Libraries.Task.running
    val loading = stringResource(R.string.loading)
    // A version of an installed library (same id or community entry): installing updates it; a guess (same name and
    // author, no id) is offered instead of chosen.
    val existing = remember(s) {
        s?.let {
            Libraries.existing(it.meta, it.name, community, CommunityFeature.uploadedFrom(ctx, community)) { lib ->
                community == null || CommunityFeature.sameSource(ctx, lib, community)
            }
        }
    }
    val replaces = existing?.takeIf { it.second }?.first
    // This very version already installed: installing it again restores it (nothing newer to update to).
    val same = replaces != null && replaces.version.isNotEmpty() && s != null && s.meta.version.isNotEmpty() &&
        Versions.compare(s.meta.version, replaces.version) == 0
    // A theme's icons: what installing makes of them (as when converting an icon pack, colour icons unless chosen).
    var content by rememberSaveable { mutableStateOf(LibraryMaker.Content.COLOR) }
    val install = stringResource(when {
        same -> R.string.reinstall
        replaces != null -> R.string.update
        else -> R.string.install_and_use
    })
    /** [asPack]: installed switched off and made into an icon pack of its own (the icon pack page shows how it goes). */
    fun start(replace: String?, asPack: Boolean = false) {
        val i = s ?: return
        inspections.take(token)
        Libraries.Task.install(ctx, i, community, replace, asPack, content = content, use = !asPack)
        // (Where it says how it goes, and what is left to do.)
        bestEffort { ctx.startActivity((if (asPack) Dest.IconPacks else Dest.Libraries).intent(ctx)) }
        installed()
    }
    // An update: what it changes against the installed version (worked out off the main thread; every picture made
    // into HomeTint's own as installing makes it, nothing saved).
    val diff by produceState<moe.shiomi.hometint.app.data.Diff?>(null, s, replaces?.id) {
        val lib = replaces
        if (s != null && lib != null) value = withContext(Dispatchers.IO) {
            runCatching { moe.shiomi.hometint.app.data.LibraryDiff.ofInspection(s, lib) }
                .onFailure { Log.w("HomeTint", "import: no comparison", it) }.getOrNull()
        }
    }
    // Cells per row from the pane's width: at least 64 dp each with 8 dp between them inside the margins, widened so
    // the row fills the width (no strip left over on the end side).
    val (columns, cell) = iconGridCells()
    // From a community: where it is listed and its catalog entry there (its ratings), looked up.
    val listed by produceState<Pair<String, Community.Entry>?>(null, community) {
        val id = community ?: return@produceState
        value = withContext(Dispatchers.IO) { CommunityFeature.listing(ctx, id) }
    }

    // The icons shown under it: colour or Monet ones.
    var showColor by rememberSaveable { mutableStateOf(true) }
    val listState = rememberLazyListState()
    Page(
        listState = listState,
        title = s?.title(locale) ?: stringResource(R.string.import_title),
        onBack = nav.back,
        fabSpace = true,
        fab = {
            if (s != null && !busy) SmallExtendedFloatingActionButton(
                text = { Text(install) },
                icon = { Icon(painterResource(if (replaces != null) R.drawable.ic_refresh else R.drawable.ic_download), contentDescription = install) },
                onClick = { start(replaces?.id) },
            )
        },
    ) {
        val r = result
        if (r == null) {
            item(contentType = "loading") {
                Box(Modifier.fillMaxWidth().padding(top = Spacing.Space700), contentAlignment = Alignment.Center) {
                    LoadingIndicator(Modifier.semantics { contentDescription = loading })
                }
            }
            return@Page
        }
        if (s == null) {
            val e = r.exceptionOrNull()
            item(contentType = "empty") {
                // (Nothing usable is not an error: the search icon; anything else is.)
                EmptyState(
                    stringResource(
                        when (e) {
                            is Libraries.NoIconsException -> R.string.import_no_icons
                            is Libraries.LockedThemeException -> R.string.theme_locked
                            is Libraries.TooLargeException -> R.string.import_too_large
                            is Safe.UnsafeZipException -> R.string.unsafe_zip
                            else -> R.string.import_failed
                        },
                    ),
                    icon = if (e is Libraries.NoIconsException) R.drawable.ic_search_off else R.drawable.ic_error,
                    error = e !is Libraries.NoIconsException,
                )
            }
            return@Page
        }
        // An info file that couldn't be read: said first, so its author sees why the name and details are missing.
        if (s.meta.broken) {
            item(contentType = "notice", key = "broken") {
                Text(
                    stringResource(R.string.library_info_unreadable),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(bottom = Spacing.Space200),
                )
            }
        }
        // Icons past the most a library holds (all of them aliases): left out, said with how many.
        if (s.leftOut > 0) {
            item(contentType = "notice", key = "left_out") {
                val numbers = java.text.NumberFormat.getIntegerInstance(locale)
                Text(
                    stringResource(R.string.import_left_out, numbers.format(s.leftOut), numbers.format(moe.shiomi.hometint.app.data.Config.MAX_LIBRARY_ICONS)),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = Spacing.Space200),
                )
            }
        }
        // Which installed library it updates (and from which version to which), with the other choice under it.
        existing?.let { (lib, sure) ->
            val title = lib.title(locale)
            group(null, 2, id = "update") { i, shapes ->
                if (i == 0) {
                    val cmp = if (lib.version.isNotEmpty() && s.meta.version.isNotEmpty()) Versions.compare(s.meta.version, lib.version) else null
                    val text = when {
                        !sure -> stringResource(R.string.update_notice_guess, title)
                        cmp == null -> stringResource(R.string.update_notice, title)
                        cmp > 0 -> stringResource(R.string.update_notice_newer, title, lib.version, s.meta.version)
                        cmp == 0 -> stringResource(R.string.update_notice_same, title)
                        else -> stringResource(R.string.update_notice_older, title, lib.version)
                    }
                    // (An older version than the installed one is worth a second look: in the error colour. Another author
                    // is said: anyone can give a zip another library's id.)
                    val otherAuthor = lib.author.isNotEmpty() && s.meta.author.isNotEmpty() && !lib.author.equals(s.meta.author, ignoreCase = true)
                    SegmentedListItem(
                        shapes = shapes, colors = segmentedColors(), verticalAlignment = listItemAlignment(),
                        leadingContent = { ListIcon(if (sure && cmp == 0) R.drawable.ic_check_circle else R.drawable.ic_refresh) },
                        supportingContent = if (otherAuthor) ({ Text(stringResource(R.string.update_author, lib.author, s.meta.author)) }) else null,
                    ) { Text(text, color = if (cmp != null && cmp < 0) MaterialTheme.colorScheme.error else androidx.compose.ui.graphics.Color.Unspecified) }
                } else {
                    SegmentedListItem(
                        onClick = { if (!busy) start(if (sure) null else lib.id) },
                        enabled = !busy,
                        shapes = shapes, colors = segmentedColors(), verticalAlignment = listItemAlignment(),
                        leadingContent = { ListIcon(if (sure) R.drawable.ic_library_add else R.drawable.ic_refresh) },
                    ) { Text(if (sure) stringResource(R.string.install_as_new) else stringResource(R.string.update_instead, title)) }
                }
            }
        }
        // What the update changes: its info, then the icons added, changed and removed.
        if (replaces != null) diffSections(diff, columns, cell, "diff", resources)
        if (s.theme) group(null, 1, id = "content") { _, shapes ->
            ChoiceRow(
                stringResource(R.string.library_content), shapes,
                listOf(
                    LibraryMaker.Content.MONO to stringResource(R.string.section_mono),
                    LibraryMaker.Content.COLOR to stringResource(R.string.section_color),
                    LibraryMaker.Content.BOTH to stringResource(R.string.content_both),
                ),
                content,
            ) { content = it }
        }
        // What it is: its picture, what it holds and what it covers here, in a group of its own (a picture is wider than
        // an icon: the other rows' text would not line up with it); then what its author says about it, as text to read.
        group(null, 1, id = "summary") { _, shapes ->
            // (Both kinds made of a theme's icons share what a library holds, as installing them does.)
            val each = if (s.theme && content.mono && content.color) moe.shiomi.hometint.app.data.Config.MAX_LIBRARY_ICONS / 2 else Int.MAX_VALUE
            val mono = if (s.theme) (if (content.mono) minOf(s.color.size, each) else 0) else s.mono.size
            val color = if (s.theme && !content.color) 0 else minOf(s.color.size, each)
            val parts = buildList {
                if (mono > 0) add(pluralStringResource(R.plurals.mono_count, mono, mono))
                if (color > 0) add(pluralStringResource(R.plurals.color_count, color, color))
            }
            SegmentedListItem(
                shapes = shapes, colors = segmentedColors(), verticalAlignment = listItemAlignment(),
                leadingContent = {
                    // The author's cover, else one made of its first icons.
                    val px = with(LocalDensity.current) { Spacing.Space700.roundToPx() }
                    val cover = s.cover
                    if (cover != null) PreviewImage("zipc:${s.file.name}:$cover", Spacing.Space700) { Libraries.thumbnail(s.file, cover, 256) }
                    else PreviewImage("zipauto:${s.file.name}:$px", Spacing.Space700) { Covers.forInspection(ctx, s, px) }
                },
                supportingContent = { Text(pluralStringResource(R.plurals.covers_apps, s.matched, s.matched)) },
                trailingContent = trailing(s.meta.version.ifEmpty { null }?.let { stringResource(R.string.version_value, it) }),
            ) { Text(listPhrase(parts)) }
        }
        // From a community, right under it: its ratings (a way to its ratings and reviews, where it is rated) and who
        // uploaded it (a way to their page: their other libraries, how to support them).
        val uploader = owner?.takeIf { community != null }
        if (community != null && CommunityFeature.enabled) group(null, if (uploader != null) 2 else 1, id = "community") { i, shapes ->
            if (i == 0) {
                val e = listed?.second
                SegmentedListItem(
                    verticalAlignment = listItemAlignment(),
                    onClick = { CommunityLibraryActivity.open(ctx, community, listed?.first, s.title(locale)) },
                    shapes = shapes,
                    colors = segmentedColors(),
                    leadingContent = { ListIcon(R.drawable.ic_reviews) },
                    // (Its ratings in Steam's words as a label over the line with the figures, as in the community's list.)
                    supportingContent = if (e == null) null else ({
                        Column(verticalArrangement = Arrangement.spacedBy(Spacing.Space50)) {
                            Text(ratingLine(e.ratingUp, e.ratingDown))
                            RatingLabel(e.ratingUp, e.ratingDown)
                        }
                    }),
                ) { Text(stringResource(R.string.review_page)) }
            } else if (uploader != null) {
                val who = ownerName ?: "@$uploader"
                SegmentedListItem(
                    verticalAlignment = listItemAlignment(),
                    onClick = { CommunityFeature.author(ctx, uploader) },
                    shapes = shapes,
                    colors = segmentedColors(),
                    leadingContent = { CommunityAvatar(who, ownerAvatar, LIST_AVATAR) },
                    supportingContent = { Text(who) },
                ) { Text(stringResource(R.string.community_uploader)) }
            }
        }
        val about = s.about(locale)
        if (about.isNotEmpty()) item(contentType = "about", key = "about") {
            // (Lined up with the text inside the rows.)
            Text(about, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.fillMaxWidth().padding(top = Spacing.Space300).padding(horizontal = Spacing.Space200))
        }
        // Under which licence, where to read more: each with its icon, so their text lines up
        // (and with the row under them).
        val homepage = s.meta.homepage
        val facts = buildList {
            if (s.meta.author.isNotEmpty()) add(Triple(R.drawable.ic_account_circle, R.string.library_author, s.meta.author))
            if (s.meta.license.isNotEmpty()) add(Triple(R.drawable.ic_license, R.string.library_license, s.meta.license))
            if (homepage != null) add(Triple(R.drawable.ic_link, R.string.library_homepage, homepage))
        }
        group(null, facts.size, key = { facts[it].second }, id = "facts") { i, shapes ->
            val (icon, label, value) = facts[i]
            if (label == R.string.library_homepage) {
                // The whole address is shown before it is opened (https only, see Safe.https).
                SegmentedListItem(
                    onClick = { bestEffort { ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, value.toUri())) } },
                    shapes = shapes, colors = segmentedColors(), verticalAlignment = listItemAlignment(),
                    leadingContent = { ListIcon(icon) },
                    supportingContent = { Text(value) },
                ) { Text(stringResource(label)) }
            } else {
                SegmentedListItem(shapes = shapes, colors = segmentedColors(), verticalAlignment = listItemAlignment(),
                    leadingContent = { ListIcon(icon) }, supportingContent = { Text(value) }) { Text(stringResource(label)) }
            }
        }
        // Installed as an icon pack of its own (the library itself switched off), the other way to install it.
        if (replaces == null) group(null, 1, id = "as_pack") { _, shapes ->
            SegmentedListItem(
                onClick = { if (!busy) start(null, asPack = true) },
                enabled = !busy,
                shapes = shapes, colors = segmentedColors(), verticalAlignment = listItemAlignment(),
                leadingContent = { ListIcon(R.drawable.ic_grid_view) },
            ) { Text(stringResource(R.string.install_as_pack)) }
        }
        /** [generate]: Monet icons generated from [list]'s colour icons, as installing makes them. */
        fun grid(list: List<Libraries.Entry>, color: Boolean, generate: Boolean = false) {
            // (Keyed by row number: an alias shows the same file twice.)
            items(list.chunked(columns).withIndex().toList(), contentType = { "row" }, key = { "r$color:${it.index}" }) { (_, row) ->
                Row(Modifier.fillMaxWidth().padding(vertical = Spacing.Space50), horizontalArrangement = Arrangement.spacedBy(Spacing.Space100)) {
                    row.forEach { e -> Cell(s, e, color, cell, generate) }
                }
            }
        }
        val mono = opened?.mono.orEmpty()
        val color = opened?.color.orEmpty()
        val hasMono = if (s.theme) content.mono && s.color.isNotEmpty() else s.mono.isNotEmpty()
        val hasColor = s.color.isNotEmpty() && (!s.theme || content.color)
        iconKinds(listState, hasMono, hasColor, showColor) { showColor = it }
        if (hasColor && (showColor || !hasMono)) grid(color, true)
        else if (hasMono) grid(if (s.theme) color else mono, false, generate = s.theme)
    }
}

@Composable
private fun Cell(s: Libraries.Inspection, e: Libraries.Entry, color: Boolean, size: androidx.compose.ui.unit.Dp, generate: Boolean = false) {
    val ctx = LocalContext.current
    val resources = LocalResources.current
    val px = with(LocalDensity.current) { size.roundToPx() }
    // (Named for screen readers: the app or file it is for.)
    Box(Modifier.size(size)) {
        PreviewImage("zip${if (generate) "gen" else ""}:${s.file.name}:${e.path}:$px", size, description = shownName(e.name)) {
            val b = Libraries.thumbnail(s.file, e.path, if (color) px else if (generate) 256 else 432) ?: return@PreviewImage null
            val glyph = if (generate) MonoGenerator.fromBitmap(b, Store.config.genMode) ?: return@PreviewImage null else b
            if (color) b else Previews.themed(ctx, glyph.toDrawable(resources), px)
        }
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package moe.shiomi.hometint.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.ListItemShapes
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import moe.shiomi.hometint.R
import moe.shiomi.hometint.app.CommunityFeature
import moe.shiomi.hometint.app.data.Community

/** Ways the authors can be ranked (the server's names) and their labels. */
internal val AUTHOR_SORTS = listOf(
    "popular" to R.string.community_sort_popular,
    "likes" to R.string.community_sort_likes,
    "downloads" to R.string.community_sort_downloads,
    "followers" to R.string.community_sort_followers,
    "libraries" to R.string.community_sort_libraries,
    "new" to R.string.community_sort_new,
)

/** The authors' ranking. */
internal fun LazyListScope.authorSorts(sort: String, onSort: (String) -> Unit) {
    item(contentType = "chips", key = "authors:sort") {
        Box(Modifier.padding(top = Spacing.Space100)) { SortChip(AUTHOR_SORTS, sort, onSort) }
    }
}

/** One author: their name, then their user name and the figure the list is ranked by, each on its line; opens their page. */
@Composable
internal fun AuthorRow(a: Community.Author, sort: String, source: String, shapes: ListItemShapes) {
    val ctx = LocalContext.current
    val figure = when (sort) {
        "downloads" -> pluralStringResource(R.plurals.community_downloads, a.downloads.coerceIn(0, Int.MAX_VALUE.toLong()).toInt(), a.downloads)
        "followers" -> pluralStringResource(R.plurals.community_followers, a.followers, a.followers)
        "libraries" -> pluralStringResource(R.plurals.library_count, a.libraries, a.libraries)
        else -> pluralStringResource(R.plurals.community_likes, a.likes, a.likes)
    }
    SegmentedListItem(
        verticalAlignment = listItemAlignment(),
        onClick = { CommunityFeature.author(ctx, a.login) },
        shapes = shapes,
        colors = segmentedColors(),
        leadingContent = { CommunityAvatar(a.who, a.avatar, LIST_AVATAR, source = source) },
        // (Their account name where they go by another; what they are ranked by at the end.)
        supportingContent = if (a.name == null && a.role == null) null else ({
            androidx.compose.foundation.layout.Column(verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(Spacing.Space50)) {
                if (a.name != null) Text("@" + a.login)
                RoleLabel(a.role)
            }
        }),
        trailingContent = trailing(figure),
    ) { Text(a.who) }
}

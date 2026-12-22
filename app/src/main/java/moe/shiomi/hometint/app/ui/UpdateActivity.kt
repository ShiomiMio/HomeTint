// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package moe.shiomi.hometint.app.ui

import android.content.Context
import android.content.Intent
import android.text.format.Formatter
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.SmallExtendedFloatingActionButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.core.net.toUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import moe.shiomi.hometint.R
import moe.shiomi.hometint.BuildConfig
import moe.shiomi.hometint.app.AppUpdates
import java.text.DateFormat
import java.util.Date
import moe.shiomi.hometint.format.bestEffort

/**
 * A newer version of HomeTint ([AppUpdates.found]): which one, what changed since this one (the changelog in the user's
 * language, else in English), and Update, which downloads it from GitHub and hands it to the system installer.
 */
class UpdateActivity : ComposeActivity() {
    @Composable
    override fun Content() {
        UpdateScreen(ActivityNav(this)) { finish() }
    }

    companion object {
        fun open(ctx: Context) = ctx.startActivity(Intent(ctx, UpdateActivity::class.java))
    }
}

@Composable
internal fun UpdateScreen(nav: Nav, done: () -> Unit) {
    val ctx = LocalContext.current
    val resources = LocalResources.current
    val locale = resources.configuration.locales[0]
    val release = AppUpdates.found
    // (Nothing to update to any more: installed meanwhile, or the test versions switched off.)
    if (release == null) {
        LaunchedEffect(Unit) { done() }
        return
    }
    // The system's confirmation, started here while the page is in front (an app in the background may not start it:
    // the system drops it without a word, so it waits for the page's next resume).
    val resumed = LocalResumeCount.current
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    val confirm = AppUpdates.confirm
    LaunchedEffect(resumed, confirm) {
        val c = confirm ?: return@LaunchedEffect
        if (!lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) return@LaunchedEffect
        AppUpdates.confirm = null
        runCatching { ctx.startActivity(c.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            .onFailure { AppUpdates.autoBlocked = false; AppUpdates.installFailed = it.message ?: it.toString() }
    }
    // Null while it is read; a failure when no changelog could be read.
    val changes by produceState<Result<List<AppUpdates.Changes>>?>(null, release.tag, locale) {
        value = withContext(Dispatchers.IO) {
            AppUpdates.changes(release, locale)?.let { Result.success(it) } ?: Result.failure(java.io.IOException("no changelog"))
        }
    }
    val progress = AppUpdates.progress
    val updateText = stringResource(R.string.update)
    Page(
        title = stringResource(R.string.version_value, release.version),
        onBack = nav.back,
        fabSpace = true,
        fab = {
            if (progress == null) SmallExtendedFloatingActionButton(
                text = { Text(updateText) },
                icon = { Icon(painterResource(R.drawable.ic_download), contentDescription = null) },
                onClick = { AppUpdates.start(ctx, release) },
            )
        },
    ) {
        // Which version, from which, what it is; where GitHub shows it, and the full changelog there.
        val fullChangelog = AppUpdates.fullChangelogUrl(locale)
        val rows = buildList {
            add("version")
            if (release.page.isNotEmpty()) add("page")
            if (fullChangelog != null) add("changelog")
        }
        group(null, rows.size, key = { rows[it] }, id = "release") { i, shapes ->
            if (rows[i] == "version") {
                // (A test version says so on its own line; then its date, its size after it.)
                val size = Formatter.formatShortFileSize(ctx, release.size)
                val date = if (release.published > 0) DateFormat.getDateInstance(DateFormat.MEDIUM, locale).format(Date(release.published)) else null
                val facts = lines(resources.getString(R.string.app_update_test_version).takeIf { release.test },
                    date?.let { resources.getString(R.string.value_detail, it, size) } ?: size)
                SegmentedListItem(
                    verticalAlignment = listItemAlignment(),
                    shapes = shapes,
                    colors = segmentedColors(),
                    leadingContent = { IconRes(R.drawable.ic_tag) },
                    supportingContent = { Text(facts) },
                ) { Text(stringResource(R.string.app_update_from_to, BuildConfig.VERSION_NAME, release.version)) }
            } else {
                val (label, url) = if (rows[i] == "page") stringResource(R.string.app_update_release_page) to release.page
                else stringResource(R.string.app_update_full_changelog) to (fullChangelog ?: "")
                NavItem(R.drawable.ic_link, label, url.removePrefix("https://"), shapes) {
                    bestEffort { ctx.startActivity(Intent(Intent.ACTION_VIEW, url.toUri())) }
                }
            }
        }
        state(progress)
        val r = changes
        when {
            r == null -> item(contentType = "loading") {
                Box(Modifier.fillMaxWidth().padding(top = Spacing.Space700), contentAlignment = Alignment.Center) {
                    val label = stringResource(R.string.loading)
                    LoadingIndicator(Modifier.semantics { contentDescription = label })
                }
            }
            r.isFailure -> item(contentType = "notice", key = "changes_failed") {
                Text(stringResource(R.string.app_update_changes_failed), style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = Spacing.Space200, end = Spacing.Space200, top = Spacing.Space300))
            }
            // Each version since this one, newest first, its entries as the changelog lists them.
            else -> r.getOrThrow().forEach { c ->
                group(resources.getString(R.string.version_value, c.version), c.items.size, id = "v:${c.version}") { i, shapes ->
                    SegmentedListItem(verticalAlignment = listItemAlignment(), shapes = shapes, colors = segmentedColors()) { Text(c.items[i]) }
                }
            }
        }
    }
}

/** The download's progress, or why it or the install failed. */
private fun LazyListScope.state(progress: Float?) {
    val failed = AppUpdates.failed
    val installFailed = AppUpdates.installFailed
    if (progress == null && failed == null && installFailed == null) return
    group(null, 1, id = "state") { _, shapes ->
        if (progress != null) {
            val label = stringResource(R.string.downloading)
            SegmentedListItem(
                verticalAlignment = listItemAlignment(),
                shapes = shapes,
                colors = segmentedColors(),
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                leadingContent = { IconRes(R.drawable.ic_download) },
                supportingContent = {
                    LinearWavyProgressIndicator(progress = { progress },
                        modifier = Modifier.fillMaxWidth().padding(top = Spacing.Space200).semantics { contentDescription = label })
                },
            ) { Text(label) }
        } else {
            val text = when {
                installFailed != null && AppUpdates.autoBlocked -> stringResource(R.string.pack_auto_blocker)
                installFailed != null -> stringResource(R.string.app_update_install_failed, installFailed)
                failed == AppUpdates.Failure.NOT_AN_UPDATE -> stringResource(R.string.app_update_not_update)
                else -> stringResource(R.string.app_update_download_failed)
            }
            SegmentedListItem(
                verticalAlignment = listItemAlignment(),
                shapes = shapes,
                colors = segmentedColors(),
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                leadingContent = { Icon(painterResource(R.drawable.ic_error), contentDescription = null, tint = MaterialTheme.colorScheme.error) },
            ) { Text(text, color = MaterialTheme.colorScheme.error) }
        }
    }
}

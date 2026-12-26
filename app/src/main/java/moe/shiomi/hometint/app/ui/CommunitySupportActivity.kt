// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package moe.shiomi.hometint.app.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.shiomi.hometint.R
import moe.shiomi.hometint.app.CommunityFeature
import moe.shiomi.hometint.app.data.Community
import moe.shiomi.hometint.app.data.PackSupport

/**
 * How people can support the signed-in user, shown with their libraries in the community catalog: payment codes,
 * addresses and pages, as an icon pack's author gives them. Every change is saved at the server at once; removing one
 * can be undone.
 */
class CommunitySupportActivity : ComposeActivity() {
    @Composable
    override fun Content() = CommunityFeature.Page(this) { CommunitySupportScreen(ActivityNav(this)) }
}

@Composable
internal fun CommunitySupportScreen(nav: Nav) {
    val ctx = LocalContext.current
    val resources = LocalResources.current
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val source = remember { Community.current(ctx) }
    // (Read once: the session is decrypted through the Keystore.)
    val signedIn = remember(source) { source != null && Community.login(ctx, source) != null }
    if (source == null || !signedIn) {
        LaunchedEffect(Unit) { nav.back?.invoke() }
        return
    }
    var reload by remember { mutableIntStateOf(0) }
    // Null while loading; the server's answer once there.
    var support by remember { mutableStateOf<List<PackSupport.Entry>?>(null) }
    var failed by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var choosingKind by rememberSaveable { mutableStateOf(false) }
    // The entry in its dialog: its kind, and its place (-1: a new one).
    var editingKind by rememberSaveable { mutableStateOf<PackSupport.Kind?>(null) }
    var editingAt by rememberSaveable { mutableIntStateOf(-1) }
    LaunchedEffect(reload) {
        failed = false
        withContext(Dispatchers.IO) { runCatching { Community.me(ctx, source).support } }
            .onSuccess { support = it }
            .onFailure {
                if (it is Community.ApiException && it.code == "signed_out") nav.back?.invoke() else failed = true
            }
    }
    fun message(text: String) = scope.launch {
        snackbar.currentSnackbarData?.dismiss()
        snackbar.showSnackbar(text, withDismissAction = true, duration = SnackbarDuration.Long)
    }
    val image: suspend (String) -> android.graphics.Bitmap? = { id -> withContext(Dispatchers.IO) { Community.code(ctx, source, id) } }

    /**
     * Saves [entries] (shown at once; put back as they were if the server refuses), one save at a time. [removed]: the
     * entry taken out and where it was, offered back with Undo.
     */
    fun save(entries: List<PackSupport.Entry>, removed: Pair<Int, PackSupport.Entry>? = null) {
        if (saving) return
        val before = support ?: return
        // (Another change: an Undo still offered for an earlier one goes.)
        snackbar.currentSnackbarData?.dismiss()
        support = entries
        saving = true
        scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { Community.setSupport(ctx, source, entries) } }
            saving = false
            r.onSuccess { now ->
                support = now
                if (removed != null) {
                    val (at, entry) = removed
                    val a = snackbar.showSnackbar(resources.getString(R.string.support_removed, entry.label),
                        actionLabel = resources.getString(R.string.undo), duration = SnackbarDuration.Long)
                    // Back where it was, in the list as it is now.
                    val current = support ?: return@onSuccess
                    if (a == SnackbarResult.ActionPerformed && entry !in current && current.size < PackSupport.MAX_ENTRIES) {
                        save(current.toMutableList().apply { add(at.coerceAtMost(size), entry) })
                    }
                }
            }.onFailure {
                support = before
                if (it is Community.ApiException && it.code == "signed_out") nav.back?.invoke() else message(communityError(resources, it))
            }
        }
    }

    Page(title = stringResource(R.string.community_support), onBack = nav.back, snackbar = snackbar) {
        val list = support
        when {
            list != null -> {
                supportGroup(
                    null, list, enabled = !saving,
                    onEdit = { i -> editingKind = list[i].kind; editingAt = i },
                    onRemove = { i -> save(list.filterIndexed { j, _ -> j != i }, removed = i to list[i]) },
                    onAdd = { choosingKind = true },
                )
                item(contentType = "footer") {
                    Text(stringResource(R.string.community_support_where), style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = Spacing.Space300).padding(horizontal = Spacing.Space200))
                }
            }
            failed -> item(contentType = "empty") {
                EmptyState(stringResource(R.string.community_unavailable), R.drawable.ic_error, error = true) {
                    FilledTonalButton(shapes = ButtonDefaults.shapes(), onClick = { reload++ }) { Text(stringResource(R.string.retry)) }
                }
            }
            else -> item(contentType = "loading") {
                val loading = stringResource(R.string.loading)
                Box(Modifier.fillMaxWidth().padding(top = Spacing.Space700), contentAlignment = Alignment.Center) {
                    LoadingIndicator(Modifier.semantics { contentDescription = loading })
                }
            }
        }
    }

    val list = support.orEmpty()
    if (choosingKind) {
        SupportKindDialog(list, onDismiss = { choosingKind = false }) {
            choosingKind = false
            editingKind = it
            editingAt = -1
        }
    }
    editingKind?.let { kind ->
        SupportDialog(kind, list.getOrNull(editingAt), image = image, onDismiss = { editingKind = null }) { e ->
            editingKind = null
            save(if (editingAt in list.indices) list.mapIndexed { j, old -> if (j == editingAt) e else old } else list + e)
        }
    }
}

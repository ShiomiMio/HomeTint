// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

// What failed on a page (data/Failures.kt), as cards at its top, and the sheet with the system's own words.
package moe.shiomi.hometint.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.ListItemShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.shiomi.hometint.R
import moe.shiomi.hometint.app.LogExport
import moe.shiomi.hometint.app.data.Failures
import moe.shiomi.hometint.app.data.UiTasks
import moe.shiomi.hometint.app.data.said

/** The failures of [page], each its own card, the newest first. */
fun LazyListScope.failures(page: String?) {
    if (page == null) return
    Failures.shown.filter { it.page == page }.forEach { f ->
        group(null, 1, id = "failure:" + f.tag) { _, shapes -> FailureItem(f, shapes) }
    }
}

/** The same above a grid. */
fun LazyGridScope.failures(page: String) {
    Failures.shown.filter { it.page == page }.forEach { f ->
        item(key = "failure:" + f.tag, span = { GridItemSpan(maxLineSpan) }, contentType = "failure") {
            FailureItem(f, ListItemDefaults.segmentedShapes(index = 0, count = 1))
        }
    }
}

@Composable
private fun FailureItem(f: Failures.Failure, shapes: ListItemShapes) {
    FailureItem(f.text(LocalResources.current), f.detail, f.action, shapes, onAction = f.act?.let { act ->
        {
            Failures.clear(f.page, f.tag)
            act()
        }
    }) { Failures.clear(f.page, f.tag) }
}

/** Opens [intent]; when nothing can, says so on [page] (with the system's reason). */
internal fun openOrSay(ctx: Context, page: String, intent: Intent): Boolean = openOrSay(page) { ctx.startActivity(intent) }

/** The same for what [open] opens: the system's file picker may be disabled or removed, and launching it then throws. */
internal fun openOrSay(page: String, open: () -> Unit): Boolean {
    Failures.clear(page, "open")
    return runCatching(open).onFailure { e ->
        Failures.show(Failures.Failure(page, "open", { it.getString(R.string.page_open_failed) }, e.said()))
    }.isSuccess
}

/** The same on a page that shows no failures, or under a sheet: said in a toast. */
internal fun openOrToast(ctx: Context, open: () -> Unit) {
    runCatching(open).onFailure { Toast.makeText(ctx.applicationContext, R.string.page_open_failed, Toast.LENGTH_SHORT).show() }
}

/**
 * One failure in the error colours: what failed, the button that helps ([action]), "Details" with the system's own
 * words, and a close button. It stays until one of them is used or it no longer holds.
 */
@Composable
fun FailureItem(text: String, detail: String?, action: Int?, shapes: ListItemShapes, onAction: (() -> Unit)?, onClose: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    var details by rememberSaveable { mutableStateOf(false) }
    val hasDetail = !detail.isNullOrBlank()
    SegmentedListItem(
        verticalAlignment = listItemAlignment(),
        shapes = shapes,
        colors = ListItemDefaults.segmentedColors(
            containerColor = scheme.errorContainer,
            contentColor = scheme.onErrorContainer,
            leadingContentColor = scheme.onErrorContainer,
            trailingContentColor = scheme.onErrorContainer,
            supportingContentColor = scheme.onErrorContainer,
        ),
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        leadingContent = { ListIcon(R.drawable.ic_error) },
        trailingContent = { TooltipIconButton(R.drawable.ic_close, stringResource(R.string.close), onClick = onClose) },
        // (Buttons under the text, as on the status card.)
        supportingContent = if (!hasDetail && (action == null || onAction == null)) null else ({
            FlowRow(horizontalArrangement = ButtonGroupDefaults.HorizontalArrangement, modifier = Modifier.padding(top = Spacing.Space100)) {
                if (action != null && onAction != null) {
                    FilledTonalButton(shapes = ButtonDefaults.shapes(), onClick = onAction) { Text(stringResource(action)) }
                }
                // (Alone it is the filled one: a text button's own padding would set it in from the text above.)
                if (hasDetail && action != null && onAction != null) TextButton(
                    shapes = ButtonDefaults.shapes(),
                    colors = ButtonDefaults.textButtonColors(contentColor = scheme.onErrorContainer),
                    onClick = { details = true },
                ) { Text(stringResource(R.string.show_details)) }
                else if (hasDetail) FilledTonalButton(shapes = ButtonDefaults.shapes(), onClick = { details = true }) { Text(stringResource(R.string.show_details)) }
            }
        }),
    ) { Text(text) }
    if (details) FailureSheet(text.lineSequence().first(), detail.orEmpty()) { details = false }
}

/** The system's own words about a failure, to copy or to send with the logs. */
@Composable
private fun FailureSheet(title: String, detail: String, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val app = ctx.applicationContext
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        UiTasks.scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching { app.contentResolver.openOutputStream(uri, "wt")?.use { LogExport.write(app, it) } ?: error("no stream") }.isSuccess
            }
            Toast.makeText(app, if (ok) R.string.log_exported else R.string.export_failed, Toast.LENGTH_SHORT).show()
        }
    }
    // (Without a file picker on the phone; said as the export's outcome is, the page being under the sheet.)
    val exportLog: () -> Unit = { openOrToast(app) { export.launch(LogExport.fileName()) } }
    val copy = {
        ctx.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText(title, title + "\n" + detail))
        // (From Android 13 on the system says it itself.)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) Toast.makeText(app, R.string.copied, Toast.LENGTH_SHORT).show()
    }
    val words: @Composable (Modifier) -> Unit = { modifier ->
        SelectionContainer(modifier) {
            Text(
                detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.verticalScroll(rememberScrollState()),
            )
        }
    }
    if (dialogForSheet()) {
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(title) },
            text = { words(Modifier) },
            confirmButton = { TextButton(shapes = ButtonDefaults.shapes(), onClick = copy) { Text(stringResource(R.string.copy)) } },
            dismissButton = {
                TextButton(shapes = ButtonDefaults.shapes(), onClick = exportLog) { Text(stringResource(R.string.export_log)) }
            },
        )
        return
    }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(start = Spacing.Space300, end = Spacing.Space300, bottom = Spacing.Space300)) {
            Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
            Spacer(Modifier.height(Spacing.Space200))
            words(Modifier.weight(1f, fill = false))
            Spacer(Modifier.height(Spacing.Space300))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.HorizontalArrangement.spacing, Alignment.End),
                modifier = Modifier.fillMaxWidth(),
            ) {
                TextButton(shapes = ButtonDefaults.shapes(), onClick = exportLog) { Text(stringResource(R.string.export_log)) }
                Button(shapes = ButtonDefaults.shapes(), onClick = copy) { Text(stringResource(R.string.copy)) }
            }
        }
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package moe.shiomi.hometint.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.WorkerThread
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.ListItemShapes
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.shiomi.hometint.R
import moe.shiomi.hometint.app.data.PackSupport
import moe.shiomi.hometint.app.data.QrPictures
import moe.shiomi.hometint.format.Safe
import moe.shiomi.hometint.format.Support
import moe.shiomi.hometint.format.bestEffort

/*
 * Ways to support an author, as icon packs and community accounts both have them: the list that edits them, the dialog
 * for one entry, and the sheet that shows them to others.
 */

/**
 * What [e] is called where others see it. A payment code named just after its service (Alipay, WeChat Pay: the name
 * in any of its usual forms) gets that service's name in the shown language; any other name stays as its author typed it.
 */
@Composable
internal fun supportName(e: PackSupport.Entry): String {
    if (e.kind != PackSupport.Kind.CODE && e.kind != PackSupport.Kind.QR) return e.label
    val key = e.label.lowercase(java.util.Locale.ROOT).filterNot { it.isWhitespace() }
    return when (key) {
        in ALIPAY_NAMES -> stringResource(R.string.pay_alipay)
        in WECHAT_PAY_NAMES -> stringResource(R.string.pay_wechat)
        else -> e.label
    }
}

private val ALIPAY_NAMES = setOf("alipay", "支付宝", "支付寶", "アリペイ", "알리페이")
private val WECHAT_PAY_NAMES = setOf("wechatpay", "weixinpay", "微信支付", "微信收款", "ウィーチャットペイ", "위챗페이")

@Composable
private fun supportKindName(kind: PackSupport.Kind): String = stringResource(when (kind) {
    // (Kept as a picture or as its QR Code's text: a payment code either way.)
    PackSupport.Kind.CODE, PackSupport.Kind.QR -> R.string.support_kind_code
    PackSupport.Kind.ADDRESS -> R.string.support_kind_address
    PackSupport.Kind.PAGE -> R.string.support_kind_page
})

private fun supportIcon(kind: PackSupport.Kind): Int = when (kind) {
    PackSupport.Kind.CODE, PackSupport.Kind.QR -> R.drawable.ic_qr_code
    PackSupport.Kind.ADDRESS -> R.drawable.ic_content_copy
    PackSupport.Kind.PAGE -> R.drawable.ic_language
}

/** Kept across rotation: kind, name, value, kind, … */
internal val SupportSaver = Saver<List<PackSupport.Entry>, ArrayList<String>>(
    save = { l -> ArrayList<String>().apply { l.forEach { add(it.kind.id); add(it.label); add(it.value) } } },
    restore = { l ->
        l.chunked(3).mapNotNull { c -> if (c.size == 3) PackSupport.Kind.of(c[0])?.let { PackSupport.Entry(it, c[1], c[2]) } else null }
    },
)

/**
 * The ways to support the author as a list group: one row each (tap to edit, the bin to remove), and one to add another
 * while there is room ([Support.MAX_ENTRIES]).
 */
internal fun LazyListScope.supportGroup(
    header: String?,
    support: List<PackSupport.Entry>,
    id: String = "support",
    enabled: Boolean = true,
    onEdit: (Int) -> Unit,
    onRemove: (Int) -> Unit,
    onAdd: () -> Unit,
) {
    val canAdd = support.size < Support.MAX_ENTRIES
    group(header, support.size + if (canAdd) 1 else 0, id = id) { i, shapes ->
        if (i < support.size) {
            val e = support[i]
            val removeText = stringResource(R.string.remove)
            SegmentedListItem(
                onClick = { onEdit(i) },
                enabled = enabled,
                shapes = shapes,
                colors = segmentedColors(),
                verticalAlignment = listItemAlignment(),
                leadingContent = { ListIcon(supportIcon(e.kind)) },
                supportingContent = {
                    // (A code kept as text: its text, as an address shows its address; plain text, not a link.)
                    Text(if (e.kind == PackSupport.Kind.CODE) supportKindName(e.kind) else e.value, maxLines = 2, overflow = TextOverflow.Ellipsis)
                },
                trailingContent = {
                    IconButton(shapes = IconButtonDefaults.shapes(), enabled = enabled, onClick = { onRemove(i) }) {
                        Icon(painterResource(R.drawable.ic_delete), contentDescription = removeText)
                    }
                },
            ) { Text(e.label) }
        } else {
            NavItem(R.drawable.ic_add, stringResource(R.string.support_add), null, shapes, enabled = enabled, onClick = onAdd)
        }
    }
}

/**
 * The kind of a new entry; payment codes only while fewer than [Support.MAX_CODES] are kept as pictures. (A code kept as
 * text is not a kind to choose: a picked code becomes one when its QR Code can be read.)
 */
@Composable
internal fun SupportKindDialog(support: List<PackSupport.Entry>, onDismiss: () -> Unit, onPick: (PackSupport.Kind) -> Unit) {
    val codes = support.count { it.kind == PackSupport.Kind.CODE }
    val kinds = PackSupport.Kind.entries.filter { it != PackSupport.Kind.QR && (it != PackSupport.Kind.CODE || codes < Support.MAX_CODES) }
        .map { it to supportKindName(it) }
    ChoiceDialog(stringResource(R.string.support_add), kinds, null, stringResource(R.string.add), onDismiss = onDismiss, onSelect = onPick)
}

/**
 * One way to support the author, as typed in: its name, and the payment code (a picture from the photo picker: kept as
 * its QR Code's text when one can be read, drawn again from it; else stored as HomeTint's own PNG), the address or the
 * https page. Saved once complete and changed. [image] draws a code picture this device doesn't hold (one at a community
 * server); the others are read from where [PackSupport.pickCode] put them.
 */
@Composable
internal fun SupportDialog(
    kind: PackSupport.Kind,
    initial: PackSupport.Entry?,
    image: (suspend (String) -> Bitmap?)? = null,
    onDismiss: () -> Unit,
    onSave: (PackSupport.Entry) -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    // (A payment code is one kind to the user, kept as a picture or as its QR Code's text.)
    val isCode = kind == PackSupport.Kind.CODE || kind == PackSupport.Kind.QR
    val label = rememberTextFieldState(initial?.label.orEmpty())
    val field = rememberTextFieldState(if (isCode) "" else initial?.value.orEmpty())
    var code by rememberSaveable { mutableStateOf(initial?.takeIf { it.kind == PackSupport.Kind.CODE }?.value) }
    var qr by rememberSaveable { mutableStateOf(initial?.takeIf { it.kind == PackSupport.Kind.QR }?.value) }
    var reading by remember { mutableStateOf(false) }
    var failed by rememberSaveable { mutableStateOf(false) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch {
            reading = true
            val picked = withContext(Dispatchers.IO) { runCatching { PackSupport.pickCode(ctx, uri) }.getOrNull() }
            reading = false
            failed = picked == null
            when (picked) {
                is PackSupport.Picked.Text -> {
                    qr = picked.text
                    code = null
                }
                is PackSupport.Picked.Picture -> {
                    code = picked.id
                    qr = null
                }
                null -> Unit
            }
        }
    }
    val preview by produceState<ImageBitmap?>(null, code) {
        value = code?.let { id ->
            withContext(Dispatchers.IO) {
                val local = PackSupport.codeFile(ctx, id)
                (if (local.isFile) BitmapFactory.decodeFile(local.path) else image?.invoke(id))?.asImageBitmap()
            }
        }
    }
    val name = PackSupport.label(label.text.toString())
    val raw = field.text.toString().trim()
    val checked = when (kind) {
        PackSupport.Kind.CODE, PackSupport.Kind.QR -> qr ?: code
        PackSupport.Kind.ADDRESS -> PackSupport.address(raw)
        PackSupport.Kind.PAGE -> Safe.https(raw)
    }
    val entryKind = if (!isCode) kind else if (qr != null) PackSupport.Kind.QR else PackSupport.Kind.CODE
    val entry = checked?.takeIf { name.isNotEmpty() }?.let { PackSupport.Entry(entryKind, name, it) }
    val bad = !isCode && raw.isNotEmpty() && checked == null
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(supportKindName(kind)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Spacing.Space100)) {
                OutlinedTextField(
                    state = label,
                    label = { Text(stringResource(R.string.support_name)) },
                    supportingText = { Text(stringResource(R.string.support_name_hint)) },
                    lineLimits = TextFieldLineLimits.SingleLine,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                )
                if (isCode) {
                    // (The picture small beside its button, as the pack's page shows it in the row: a large one pushed the
                    // dialog's buttons under the keyboard. A code read as text is drawn again from it.)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.Space200)) {
                        val text = qr
                        when {
                            reading -> Box(Modifier.size(Spacing.Space700), contentAlignment = Alignment.Center) { LoadingIndicator() }
                            text != null -> QrImage(text, name.ifEmpty { null }, Modifier.size(Spacing.Space700))
                            else -> preview?.let { Image(it, contentDescription = name.ifEmpty { null }, modifier = Modifier.size(Spacing.Space700)) }
                        }
                        FilledTonalButton(shapes = ButtonDefaults.shapes(), enabled = !reading, onClick = {
                            pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                        }) { Text(stringResource(if (code == null && qr == null) R.string.support_pick_image else R.string.support_change_image)) }
                    }
                    if (failed) Text(stringResource(R.string.support_image_failed), color = MaterialTheme.colorScheme.error)
                } else {
                    OutlinedTextField(
                        state = field,
                        label = { Text(stringResource(if (kind == PackSupport.Kind.ADDRESS) R.string.support_address else R.string.support_page)) },
                        isError = bad,
                        supportingText = if (bad) ({
                            Text(stringResource(if (kind == PackSupport.Kind.ADDRESS) R.string.support_address_invalid else R.string.homepage_invalid))
                        }) else null,
                        lineLimits = TextFieldLineLimits.SingleLine,
                        keyboardOptions = KeyboardOptions(keyboardType = if (kind == PackSupport.Kind.PAGE) KeyboardType.Uri else KeyboardType.Ascii),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(shapes = ButtonDefaults.shapes(), enabled = entry != null && entry != initial && !reading, onClick = { entry?.let(onSave) }) {
                Text(stringResource(R.string.save))
            }
        },
        dismissButton = { TextButton(shapes = ButtonDefaults.shapes(), onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) } },
    )
}

/**
 * Someone's ways to be supported, for others, in a bottom sheet (m3 Bottom sheets: supplementary content), as a list
 * group: a page opens in the browser, an address is copied, a code opens large with a way to save it (a code on this
 * very phone can only be scanned from the gallery). [image] draws a code picture by its value; a code kept as text is
 * drawn from it ([QrImage]).
 */
@Composable
internal fun SupportEntriesSheet(
    title: String,
    entries: List<PackSupport.Entry>,
    image: suspend (String) -> Bitmap?,
    onDismiss: () -> Unit,
    message: (String) -> Unit,
) {
    val ctx = LocalContext.current
    var showing by rememberSaveable { mutableStateOf<Int?>(null) }
    val list = @Composable {
        entries.forEachIndexed { i, e ->
            Box(Modifier.padding(bottom = if (i < entries.size - 1) ListItemDefaults.SegmentedGap else 0.dp)) {
                SupportEntryItem(e, ListItemDefaults.segmentedShapes(index = i, count = entries.size), message) { showing = i }
            }
        }
    }
    if (dialogForSheet()) AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Column(Modifier.verticalScroll(rememberScrollState())) { list() } },
        confirmButton = { TextButton(shapes = ButtonDefaults.shapes(), onClick = onDismiss) { Text(stringResource(R.string.close)) } },
    ) else ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(horizontal = Spacing.Space200).padding(bottom = Spacing.Space300).navigationBarsPadding()) {
            Text(
                title,
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(start = Spacing.Space200, bottom = Spacing.Space200),
            )
            list()
        }
    }
    val e = showing?.let(entries::getOrNull)
    if (e != null) {
        val scope = rememberCoroutineScope()
        val qr = e.kind == PackSupport.Kind.QR
        // (What is saved: a code kept as text drawn large enough to print.)
        var unread by remember(e.value) { mutableStateOf(false) }
        val picture by produceState<Bitmap?>(null, e.value) {
            value = withContext(Dispatchers.IO) { runCatching { if (qr) QrPictures.bitmap(e.value, QR_SAVE_SIDE) else image(e.value) }.getOrNull() }
            unread = value == null
        }
        val saved = stringResource(R.string.image_saved)
        val failed = stringResource(R.string.support_image_failed)
        val name = supportName(e)
        AlertDialog(
            onDismissRequest = { showing = null },
            title = { Text(name) },
            text = {
                Box(Modifier.fillMaxWidth().aspectRatio(1f), contentAlignment = Alignment.Center) {
                    val p = picture
                    if (qr) QrImage(e.value, name, Modifier.fillMaxWidth())
                    else if (p != null) Image(p.asImageBitmap(), contentDescription = name, modifier = Modifier.fillMaxWidth().aspectRatio(1f))
                    else if (unread) Text(failed, color = MaterialTheme.colorScheme.error)
                    else LoadingIndicator()
                }
            },
            confirmButton = {
                TextButton(shapes = ButtonDefaults.shapes(), enabled = picture != null, onClick = {
                    val p = picture ?: return@TextButton
                    scope.launch {
                        val ok = withContext(Dispatchers.IO) { runCatching { saveToPictures(ctx, p, name) }.getOrDefault(false) }
                        message(if (ok) saved else failed)
                    }
                }) { Text(stringResource(R.string.save_image)) }
            },
            dismissButton = { TextButton(shapes = ButtonDefaults.shapes(), onClick = { showing = null }) { Text(stringResource(R.string.close)) } },
        )
    }
}

/** One entry in [SupportEntriesSheet] (Android 13 and later confirm a copy themselves: [message] only before that). */
@Composable
private fun SupportEntryItem(e: PackSupport.Entry, shapes: ListItemShapes, message: (String) -> Unit, showCode: () -> Unit) {
    val ctx = LocalContext.current
    val copied = stringResource(R.string.copied)
    val name = supportName(e)
    when (e.kind) {
        PackSupport.Kind.PAGE -> NavItem(R.drawable.ic_volunteer_activism, name, e.value.toUri().host, shapes) {
            bestEffort { ctx.startActivity(Intent(Intent.ACTION_VIEW, e.value.toUri())) }
        }
        PackSupport.Kind.CODE, PackSupport.Kind.QR -> NavItem(R.drawable.ic_qr_code, name, null, shapes, onClick = showCode)
        PackSupport.Kind.ADDRESS -> SegmentedListItem(
            onClick = {
                ctx.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText(name, e.value))
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) message(copied)
            },
            verticalAlignment = listItemAlignment(),
            shapes = shapes,
            colors = segmentedColors(),
            leadingContent = { ListIcon(R.drawable.ic_content_copy) },
            // (An address is one long word: its middle gives way, both ends stay readable to compare.)
            supportingContent = { Text(e.value, maxLines = 1, overflow = TextOverflow.MiddleEllipsis) },
        ) { Text(name) }
    }
}

/** About how large a code kept as text is drawn to be saved (px a side, quiet zone included). */
private const val QR_SAVE_SIDE = 1024

/**
 * A payment code kept as text, drawn as a QR Code ([QrPictures]: level L, square modules, the quiet zone): black on
 * white in both themes, as scanners read best, whole pixels a module, as large as fits a square of [modifier]'s width.
 * [label] names it for screen readers (the text itself is not shown as a link).
 */
@Composable
private fun QrImage(text: String, label: String?, modifier: Modifier = Modifier) {
    BoxWithConstraints(modifier.aspectRatio(1f), contentAlignment = Alignment.Center) {
        val px = constraints.maxWidth
        val picture by produceState<ImageBitmap?>(null, text, px) {
            value = withContext(Dispatchers.Default) { runCatching { QrPictures.bitmap(text, px).asImageBitmap() }.getOrNull() }
        }
        val p = picture ?: return@BoxWithConstraints
        // (At its own size, never smoothed: every module stays sharp.)
        Image(p, contentDescription = label, filterQuality = FilterQuality.None, modifier = Modifier.size(with(LocalDensity.current) { p.width.toDp() }))
    }
}

/** [bitmap] as a PNG in Pictures/HomeTint (no permission needed for the app's own pictures); whether it worked. */
@WorkerThread
internal fun saveToPictures(ctx: Context, bitmap: Bitmap, name: String): Boolean {
    val resolver = ctx.contentResolver
    // (A name the file system takes as it is: letters, digits and a few marks.)
    val file = name.map { if (it.isLetterOrDigit() || it in " -_()") it else '_' }.joinToString("").trim().ifEmpty { "HomeTint" }
    val values = ContentValues().apply {
        put(MediaStore.Images.Media.DISPLAY_NAME, "$file.png")
        put(MediaStore.Images.Media.MIME_TYPE, "image/png")
        put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/HomeTint")
        put(MediaStore.Images.Media.IS_PENDING, 1)
    }
    val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return false
    return try {
        resolver.openOutputStream(uri, "wt")?.use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) } ?: error("no stream")
        resolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
        true
    } catch (e: Exception) {
        resolver.delete(uri, null, null)
        false
    }
}

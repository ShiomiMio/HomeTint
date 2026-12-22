// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package moe.shiomi.hometint.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.ListItemShapes
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.core.net.toUri
import moe.shiomi.hometint.R
import moe.shiomi.hometint.format.Contacts
import moe.shiomi.hometint.format.Contacts.Kind
import moe.shiomi.hometint.format.bestEffort

/*
 * Ways to reach an author, as icon packs and community accounts both have them: the list that edits them, the dialogs
 * for one, and the row that shows one to others (a tap opens its page, or copies it where there is none).
 */

/** A kind's name: the service's own for Telegram, X and QQ; [Kind.LINK] and [Kind.TEXT] are "custom" to the user. */
@Composable
private fun contactKindName(kind: Kind): String = when (kind) {
    Kind.TELEGRAM -> "Telegram"
    Kind.X -> "X"
    Kind.QQ -> "QQ"
    Kind.WECHAT -> stringResource(R.string.contact_kind_wechat)
    Kind.COOLAPK -> stringResource(R.string.contact_kind_coolapk)
    Kind.EMAIL -> stringResource(R.string.community_contact_email)
    Kind.LINK, Kind.TEXT -> stringResource(R.string.contact_kind_custom)
}

/** What a row calls a contact: the author's own name for it, else its kind (a link without a name: "Link"). */
@Composable
internal fun contactTitle(c: Contacts.Entry): String = when {
    c.label.isNotEmpty() -> c.label
    c.kind == Kind.LINK -> stringResource(R.string.community_contact_link)
    else -> contactKindName(c.kind)
}

/** What a tap does, as its icon: e-mail, a page opened, or the value copied. */
private fun contactIcon(kind: Kind): Int = when {
    kind == Kind.EMAIL -> R.drawable.ic_mail
    Contacts.link(kind, "x") != null -> R.drawable.ic_link
    else -> R.drawable.ic_content_copy
}

/** Kept across rotation: kind, name, value, kind, … */
internal val ContactSaver = Saver<List<Contacts.Entry>, ArrayList<String>>(
    save = { l -> ArrayList<String>().apply { l.forEach { add(it.kind.id); add(it.label); add(it.value) } } },
    restore = { l -> l.chunked(3).mapNotNull { c -> if (c.size == 3) Contacts.entry(c[0], c[1], c[2]) else null } },
)

/**
 * Contacts as a list group to edit: one row each (tap to change, the bin to remove), and one to add another while there
 * is room ([Contacts.MAX_ENTRIES]).
 */
internal fun LazyListScope.contactGroup(
    header: String?,
    contacts: List<Contacts.Entry>,
    id: String = "contacts",
    enabled: Boolean = true,
    onEdit: (Int) -> Unit,
    onRemove: (Int) -> Unit,
    onAdd: () -> Unit,
) {
    val canAdd = contacts.size < Contacts.MAX_ENTRIES
    group(header, contacts.size + if (canAdd) 1 else 0, key = { if (it < contacts.size) "c:$it:" + contacts[it].value else "add" }, id = id) { i, shapes ->
        if (i < contacts.size) {
            val c = contacts[i]
            SegmentedListItem(
                onClick = { onEdit(i) },
                enabled = enabled,
                shapes = shapes,
                colors = segmentedColors(),
                verticalAlignment = listItemAlignment(),
                leadingContent = { ListIcon(contactIcon(c.kind)) },
                supportingContent = { Text(c.shown, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                trailingContent = {
                    IconButton(shapes = IconButtonDefaults.shapes(), enabled = enabled, onClick = { onRemove(i) }) {
                        Icon(painterResource(R.drawable.ic_delete), contentDescription = stringResource(R.string.remove))
                    }
                },
            ) { Text(contactTitle(c)) }
        } else {
            NavItem(R.drawable.ic_add, stringResource(R.string.contact_add), null, shapes, enabled = enabled, onClick = onAdd)
        }
    }
}

/** The kind of a new contact; [Kind.TEXT] stands for "custom" (a page or a line of text, as what is typed turns out). */
@Composable
internal fun ContactKindDialog(onDismiss: () -> Unit, onPick: (Kind) -> Unit) {
    val kinds = listOf(Kind.TELEGRAM, Kind.X, Kind.WECHAT, Kind.QQ, Kind.COOLAPK, Kind.EMAIL, Kind.TEXT).map { it to contactKindName(it) }
    ChoiceDialog(stringResource(R.string.contact_add), kinds, null, stringResource(R.string.add), onDismiss = onDismiss, onSelect = onPick)
}

/**
 * One contact as typed in: for a named kind its user name, ID, number or address (a pasted page of the service gives
 * the user name: shown as it will appear); for a custom one a name and a page or a line of text. Saved once complete and
 * changed.
 */
@Composable
internal fun ContactDialog(kind: Kind, initial: Contacts.Entry?, onDismiss: () -> Unit, onSave: (Contacts.Entry) -> Unit) {
    val custom = kind.custom
    val name = rememberTextFieldState(initial?.label.orEmpty())
    val field = rememberTextFieldState(initial?.value.orEmpty())
    val raw = field.text.toString().trim()
    val type = if (custom) Contacts.customKind(raw) else kind
    val value = Contacts.clean(type, raw)
    val entry = value?.let { Contacts.entry(type.id, name.text.toString(), it) }
    val bad = raw.isNotEmpty() && value == null
    val shown = value?.let { Contacts.shown(type, it) }?.takeIf { it != raw }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(contactKindName(kind)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Spacing.Space100)) {
                if (custom) OutlinedTextField(
                    state = name,
                    label = { Text(stringResource(R.string.support_name)) },
                    lineLimits = TextFieldLineLimits.SingleLine,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                )
                OutlinedTextField(
                    state = field,
                    label = {
                        Text(when (kind) {
                            Kind.TELEGRAM, Kind.X -> stringResource(R.string.contact_username)
                            Kind.WECHAT -> stringResource(R.string.contact_wechat_id)
                            Kind.QQ -> stringResource(R.string.contact_qq_number)
                            Kind.COOLAPK -> "UID"
                            Kind.EMAIL -> stringResource(R.string.contact_email_address)
                            Kind.LINK, Kind.TEXT -> stringResource(R.string.contact_custom_value)
                        })
                    },
                    isError = bad,
                    supportingText = when {
                        bad -> ({ Text(stringResource(R.string.contact_invalid)) })
                        shown != null -> ({ Text(stringResource(R.string.contact_shown_as, shown)) })
                        else -> null
                    },
                    lineLimits = TextFieldLineLimits.SingleLine,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = when (kind) {
                            Kind.QQ, Kind.COOLAPK -> KeyboardType.Number
                            Kind.EMAIL -> KeyboardType.Email
                            Kind.TELEGRAM, Kind.X, Kind.WECHAT -> KeyboardType.Ascii
                            Kind.LINK, Kind.TEXT -> KeyboardType.Text
                        },
                        imeAction = ImeAction.Done,
                    ),
                    onKeyboardAction = { if (entry != null && entry != initial) onSave(entry) },
                    modifier = Modifier.fillMaxWidth().let { if (custom) it else it.focusRequester(focus) },
                )
            }
        },
        confirmButton = {
            TextButton(shapes = ButtonDefaults.shapes(), enabled = entry != null && entry != initial, onClick = { entry?.let(onSave) }) {
                Text(stringResource(R.string.save))
            }
        },
        dismissButton = { TextButton(shapes = ButtonDefaults.shapes(), onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) } },
    )
}

/**
 * A contact shown to others: its kind (or name) and how it reads ("@name"); a tap opens its page or e-mail app, or copies
 * it where there is none (Android 13 and later confirm a copy themselves: [message] only before that).
 */
@Composable
internal fun ContactItem(c: Contacts.Entry, shapes: ListItemShapes, message: (String) -> Unit) {
    val ctx = LocalContext.current
    val title = contactTitle(c)
    val copied = stringResource(R.string.copied)
    SegmentedListItem(
        onClick = {
            val link = c.link
            if (link != null) bestEffort { ctx.startActivity(Intent(Intent.ACTION_VIEW, link.toUri())) }
            else {
                ctx.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText(title, c.value))
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) message(copied)
            }
        },
        verticalAlignment = listItemAlignment(),
        shapes = shapes,
        colors = segmentedColors(),
        leadingContent = { ListIcon(contactIcon(c.kind)) },
        supportingContent = { Text(c.shown, maxLines = 1, overflow = TextOverflow.Ellipsis) },
    ) { Text(title) }
}

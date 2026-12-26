// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package moe.shiomi.hometint.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedListItem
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.shiomi.hometint.R
import moe.shiomi.hometint.app.CommunityFeature
import moe.shiomi.hometint.app.data.AvatarPicture
import moe.shiomi.hometint.app.data.Community
import moe.shiomi.hometint.format.Contacts
import moe.shiomi.hometint.format.Safe

/**
 * What the signed-in user shows of themselves on their author page: their picture (GitHub's, one they upload, or none),
 * a few lines about them, and how people can reach them about their libraries (Telegram, e-mail, pages…). Every change
 * is saved at the server at once; removing a contact or the uploaded picture can be undone.
 */
class CommunityProfileActivity : ComposeActivity() {
    @Composable
    override fun Content() = CommunityFeature.Page(this) { CommunityProfileScreen(ActivityNav(this)) }
}

@Composable
internal fun CommunityProfileScreen(nav: Nav) {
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
    var bio by remember { mutableStateOf<String?>(null) }
    // A bio that couldn't be saved yet, as it was typed.
    var bioDraft by rememberSaveable { mutableStateOf<String?>(null) }
    var contacts by remember { mutableStateOf<List<Contacts.Entry>?>(null) }
    var failed by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    // Their picture as the server has it, and how they are shown (their initial when there is no picture).
    var avatar by remember { mutableStateOf<Community.Avatar?>(null) }
    var shown by remember { mutableStateOf("") }
    // A picture being uploaded, chosen or deleted; a picked one being uploaded.
    var avatarBusy by remember { mutableStateOf(false) }
    var uploading by remember { mutableStateOf(false) }
    // The dialog open: "bio", "kind" (a new contact's), or a contact kind's id; the contact it edits (-1: a new one).
    var dialog by rememberSaveable { mutableStateOf<String?>(null) }
    var editingAt by rememberSaveable { mutableIntStateOf(-1) }
    LaunchedEffect(reload) {
        failed = false
        withContext(Dispatchers.IO) { runCatching { Community.me(ctx, source) } }
            .onSuccess {
                bio = it.bio
                contacts = it.contacts
                avatar = it.avatar
                shown = it.name.ifEmpty { "@" + it.login }
            }
            .onFailure { if (it is Community.ApiException && it.code == "signed_out") nav.back?.invoke() else failed = true }
    }
    fun message(text: String) = scope.launch {
        snackbar.currentSnackbarData?.dismiss()
        snackbar.showSnackbar(text, withDismissAction = true, duration = SnackbarDuration.Long)
    }

    /**
     * Saves [newBio] and [newContacts] (shown at once; put back as they were if the server refuses), one save at a time.
     * [removed]: the contact taken out and where it was, offered back with Undo.
     */
    fun save(newBio: String, newContacts: List<Contacts.Entry>, removed: Pair<Int, Contacts.Entry>? = null) {
        if (saving) return
        val beforeBio = bio ?: return
        val before = contacts ?: return
        // (Another change: an Undo still offered for an earlier one goes.)
        snackbar.currentSnackbarData?.dismiss()
        bio = newBio
        contacts = newContacts
        saving = true
        scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { Community.setProfile(ctx, source, newBio, newContacts) } }
            saving = false
            r.onSuccess { (b, c) ->
                bioDraft = null
                bio = b
                contacts = c
                if (removed != null) {
                    val (at, contact) = removed
                    val a = snackbar.showSnackbar(resources.getString(R.string.support_removed, contact.shown),
                        actionLabel = resources.getString(R.string.undo), duration = SnackbarDuration.Long)
                    // Back where it was, in the list as it is now (the bio too as it is now).
                    val now = contacts ?: return@onSuccess
                    if (a == SnackbarResult.ActionPerformed && contact !in now && now.size < Community.CONTACTS_MAX) {
                        save(bio ?: b, now.toMutableList().apply { add(at.coerceAtMost(size), contact) })
                    }
                }
            }.onFailure {
                bio = beforeBio
                contacts = before
                if (it is Community.ApiException && it.code == "signed_out") nav.back?.invoke() else message(communityError(resources, it))
                // (Not saved, and it may still be: back to what was typed.)
                if (newBio != beforeBio) {
                    bioDraft = newBio
                    if (mayStillWork(it) && dialog == null) dialog = "bio"
                }
            }
        }
    }

    fun avatarFailed(e: Throwable) {
        if (e is Community.ApiException && e.code == "signed_out") {
            nav.back?.invoke()
            return
        }
        message(communityError(resources, e))
        // (Removed by an administrator meanwhile: the page shows it.)
        if (e is Community.ApiException && e.code == "avatar_locked") reload++
    }

    /** Shows [choice] at once, then sets it at the server (put back if refused). */
    fun chooseAvatar(choice: String) {
        val before = avatar ?: return
        if (avatarBusy || choice == before.choice) return
        avatar = before.copy(choice = choice)
        avatarBusy = true
        scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { Community.setAvatar(ctx, source, choice) } }
            avatarBusy = false
            r.onSuccess { avatar = it }.onFailure {
                avatar = before
                avatarFailed(it)
            }
        }
    }

    // A picture from the system's photo picker: its middle square, made ready here (AvatarPicture), then uploaded.
    val pickAvatar = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri == null || avatarBusy) return@rememberLauncherForActivityResult
        avatarBusy = true
        uploading = true
        scope.launch {
            val png = withContext(Dispatchers.IO) { runCatching { AvatarPicture.prepare(ctx, uri) }.getOrNull() }
            if (png == null) {
                avatarBusy = false
                uploading = false
                message(resources.getString(R.string.support_image_failed))
                return@launch
            }
            val r = withContext(Dispatchers.IO) { runCatching { Community.uploadAvatar(ctx, source, png) } }
            avatarBusy = false
            uploading = false
            r.onSuccess { avatar = it }.onFailure(::avatarFailed)
        }
    }
    fun pickPicture() {
        if (!avatarBusy) pickAvatar.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    }

    /**
     * Deletes the uploaded picture at once, with Undo (m3 Lists and Snackbar: a removal taken back from its snackbar):
     * the server's own copy is kept here until then, to be uploaded again (and chosen again, if it was).
     */
    fun removeAvatar() {
        val before = avatar ?: return
        val id = before.custom ?: return
        if (avatarBusy) return
        avatarBusy = true
        scope.launch {
            val r = withContext(Dispatchers.IO) {
                runCatching {
                    val kept = Community.avatarBytes(ctx, source, id)
                    Community.deleteAvatar(ctx, source) to kept
                }
            }
            avatarBusy = false
            r.onSuccess { (now, kept) ->
                avatar = now
                snackbar.currentSnackbarData?.dismiss()
                val a = snackbar.showSnackbar(resources.getString(R.string.community_avatar_removed),
                    actionLabel = kept?.let { resources.getString(R.string.undo) }, withDismissAction = kept == null, duration = SnackbarDuration.Long)
                if (a != SnackbarResult.ActionPerformed || kept == null) return@onSuccess
                avatarBusy = true
                val back = withContext(Dispatchers.IO) {
                    runCatching {
                        val up = Community.uploadAvatar(ctx, source, kept)
                        if (before.choice != up.choice) Community.setAvatar(ctx, source, before.choice) else up
                    }
                }
                avatarBusy = false
                back.onSuccess { avatar = it }.onFailure(::avatarFailed)
            }.onFailure(::avatarFailed)
        }
    }

    val contactsHeader = stringResource(R.string.community_contacts)
    Page(title = stringResource(R.string.community_profile), onBack = nav.back, snackbar = snackbar) {
        val b = bio
        val list = contacts
        when {
            b != null && list != null -> {
                // The picture: which one is shown (GitHub's, one of their own, none; the picture beside it). Their own
                // chosen with none uploaded yet: one picked first. While their own is shown: another one picked, or it
                // deleted (with Undo). Removed by an administrator: said, with nothing to do.
                val a = avatar
                val changing = a != null && !a.locked && (uploading || a.choice == "custom" && a.custom != null)
                if (a != null) group(null, if (changing) 2 else 1, id = "avatar") { i, shapes ->
                    val title = stringResource(R.string.community_avatar)
                    when {
                        a.locked -> SegmentedListItem(
                            verticalAlignment = listItemAlignment(),
                            shapes = shapes,
                            colors = segmentedColors(),
                            leadingContent = { Monogram(shown, LIST_AVATAR) },
                            supportingContent = { Text(stringResource(R.string.community_avatar_locked)) },
                        ) { Text(title) }
                        i == 0 -> ChoiceRow(
                            title = title,
                            shapes = shapes,
                            options = listOf(
                                "github" to stringResource(R.string.community_avatar_github),
                                "custom" to stringResource(R.string.community_avatar_custom),
                                "none" to stringResource(R.string.community_avatar_none),
                            ),
                            selected = a.choice,
                            // (Others see their initial until an administrator looks.)
                            supporting = stringResource(R.string.community_hidden).takeIf { a.hidden && a.chosen != null },
                            leading = { CommunityAvatar(shown, a.chosen, LIST_AVATAR, source = source) },
                            // (Uploading one chooses it.)
                            onSelect = { if (it == "custom" && a.custom == null) pickPicture() else chooseAvatar(it) },
                        )
                        else -> SegmentedListItem(
                            verticalAlignment = listItemAlignment(),
                            onClick = ::pickPicture,
                            enabled = !avatarBusy,
                            shapes = shapes,
                            colors = segmentedColors(),
                            // (Its icon in a slot as wide as the picture above, so the texts line up.)
                            leadingContent = { Box(Modifier.size(LIST_AVATAR), contentAlignment = Alignment.Center) { ListIcon(R.drawable.ic_edit) } },
                            trailingContent = {
                                if (avatarBusy) {
                                    val busy = stringResource(R.string.loading)
                                    LoadingIndicator(Modifier.size(Spacing.Space300).semantics { contentDescription = busy })
                                } else if (a.custom != null) {
                                    IconButton(shapes = IconButtonDefaults.shapes(), onClick = ::removeAvatar) {
                                        Icon(painterResource(R.drawable.ic_delete), contentDescription = stringResource(R.string.delete))
                                    }
                                }
                            },
                        ) { Text(stringResource(R.string.support_change_image)) }
                    }
                }
                group(null, 1, id = "bio") { _, shapes ->
                    NavItem(R.drawable.ic_edit, stringResource(R.string.community_bio), b.ifEmpty { stringResource(R.string.not_set) }, shapes,
                        enabled = !saving) { dialog = "bio" }
                }
                // Each contact (tapped: changed; its button: removed, with Undo), then adding one while there is room.
                contactGroup(
                    contactsHeader, list, enabled = !saving,
                    onEdit = { i ->
                        editingAt = i
                        dialog = list[i].kind.id
                    },
                    onRemove = { i -> save(b, list.filterIndexed { j, _ -> j != i }, removed = i to list[i]) },
                    onAdd = {
                        editingAt = -1
                        dialog = "kind"
                    },
                )
                item(contentType = "footer") {
                    Text(stringResource(R.string.community_contacts_public), style = MaterialTheme.typography.bodyMedium,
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

    val b = bio.orEmpty()
    val list = contacts.orEmpty()
    when (dialog) {
        "bio" -> TextInputDialog(
            title = stringResource(R.string.community_bio), initial = bioDraft ?: b, confirm = stringResource(R.string.save), multiline = true,
            // (Emptied: no bio.)
            check = { Safe.text(it, Community.BIO_MAX, multiline = true).trim() },
            onDismiss = {
                dialog = null
                bioDraft = null
            },
        ) { text ->
            dialog = null
            save(text, list)
        }
        "kind" -> ContactKindDialog(onDismiss = { dialog = null }) { kind ->
            editingAt = -1
            dialog = kind.id
        }
        else -> Contacts.Kind.of(dialog)?.let { kind ->
            val old = list.getOrNull(editingAt)
            ContactDialog(kind, old, onDismiss = { dialog = null }) { c ->
                dialog = null
                save(b, if (old != null) list.mapIndexed { j, x -> if (j == editingAt) c else x } else list + c)
            }
        }
    }
}

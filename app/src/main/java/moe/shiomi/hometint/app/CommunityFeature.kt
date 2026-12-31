// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app

import android.app.Activity
import android.content.Context
import android.content.Intent
import androidx.annotation.WorkerThread
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import moe.shiomi.hometint.app.data.Community
import moe.shiomi.hometint.app.data.LibraryRef
import moe.shiomi.hometint.app.data.Store
import moe.shiomi.hometint.app.data.Wishes
import moe.shiomi.hometint.app.ui.ImportPreviewActivity
import moe.shiomi.hometint.app.ui.CommunityActivity
import moe.shiomi.hometint.app.ui.UploadActivity

/**
 * The community libraries, as the rest of the app reaches them. Settings can switch them off: no community entries then,
 * and nothing here connects (libraries installed from a community keep working).
 */
object CommunityFeature {
    /** On unless switched off in Settings (Compose state: pages follow the switch). */
    val enabled: Boolean get() = UiPrefs.community

    /**
     * A community page: closes as soon as the switch is off (a page left open beside Settings in two panes, or brought
     * back from Recents), so it never connects then.
     */
    @Composable
    fun Page(activity: Activity, content: @Composable () -> Unit) {
        if (enabled) content() else LaunchedEffect(Unit) { activity.finish() }
    }

    fun browse(ctx: Context) = ctx.startActivity(moe.shiomi.hometint.app.ui.MainActivity.tab(ctx, moe.shiomi.hometint.app.ui.Tab.COMMUNITY))

    /** The community page, signing in at once (asked first the first time: its privacy policy). */
    fun signIn(ctx: Context) = ctx.startActivity(signInIntent(ctx))

    fun signInIntent(ctx: Context): Intent = Intent(ctx, CommunityActivity::class.java).putExtra(CommunityActivity.EXTRA_SIGN_IN, true)

    /** Signed in at the source community library [communityId] (installed here) most likely came from. */
    @WorkerThread
    fun signedInAt(ctx: Context, communityId: String): Boolean = if (!enabled) false else
        runCatching { Community.sourceOf(ctx, communityId)?.let { Community.login(ctx, it) } != null }.getOrDefault(false)

    /** Community library [communityId] as it is listed (its ratings too), with where; null while switched off or unread. */
    @WorkerThread
    fun listing(ctx: Context, communityId: String): Pair<String, Community.Entry>? = if (!enabled) null else
        runCatching { Community.sourceOf(ctx, communityId)?.let { it to Community.library(ctx, it, communityId) } }.getOrNull()

    /**
     * Where [library] was installed from and how that catalog listed it at the last visit (nothing is fetched); null for one
     * of the user's own, or while switched off: what can be wished for and said about it.
     */
    @WorkerThread
    fun remembered(ctx: Context, library: LibraryRef): Pair<String, Community.Entry>? = if (!enabled) null else runCatching {
        val source = Community.cameFrom(ctx, library) ?: return null
        val e = library.community?.let { Community.remembered(ctx, source, it) } ?: return null
        (source to e).takeIf { e.owner == null || !e.owner.equals(Community.login(ctx, source), ignoreCase = true) }
    }.getOrNull()

    /** Something can be wished for: a library takes wishes, as far as the last visit tells (nothing is fetched; never visited: maybe). */
    @WorkerThread
    fun takesWishes(ctx: Context): Boolean = if (!enabled) false else runCatching {
        val source = Community.current(ctx) ?: return false
        val login = Community.login(ctx, source)
        Community.remembered(ctx, source)?.any { Wishes.takes(it, login) } != false
    }.getOrDefault(false)

    /** Signed in at the current source (libraries are downloaded only then). */
    fun signedIn(ctx: Context): Boolean = enabled && runCatching { Community.current(ctx)?.let { Community.login(ctx, it) } != null }.getOrDefault(false)

    /** Who is signed in at the current source and what is new for them, asked from its server; null: nobody, or it can't be reached. */
    fun me(ctx: Context): Community.Me? = if (!enabled) null else
        runCatching { Community.current(ctx)?.takeIf { Community.login(ctx, it) != null }?.let { Community.me(ctx, it) } }.getOrNull()

    /** The library here this phone uploaded as community entry [community] (at the current source), if any. */
    fun uploadedFrom(ctx: Context, community: String?): String? = if (!enabled || community == null) null else runCatching {
        val s = Community.current(ctx) ?: return null
        Store.config.libraries.firstOrNull { Community.uploaded(ctx, it.id, s) == community }?.id
    }.getOrNull()

    /** One uploader's page ([owner]: their GitHub user name): their libraries, how to support them. */
    fun author(ctx: Context, owner: String) =
        ctx.startActivity(Intent(ctx, CommunityActivity::class.java).putExtra(CommunityActivity.EXTRA_OWNER, owner))

    /** The start page's line for it: the source, and who is signed in there. */
    fun summary(ctx: Context): String? = if (!enabled) null else runCatching {
        val s = Community.current(ctx) ?: return null
        listOfNotNull(s.removePrefix("https://").removeSuffix("/"), Community.login(ctx, s)?.let { "@$it" }).joinToString("\n")
    }.getOrNull()

    fun upload(ctx: Context, libraryId: String) =
        ctx.startActivity(Intent(ctx, UploadActivity::class.java).putExtra(UploadActivity.EXTRA_LIBRARY, libraryId))

    /** Libraries from a community catalog with a newer version there, from the catalogs' last copies: id -> version. */
    @WorkerThread
    fun updates(ctx: Context, libraries: List<LibraryRef>): Map<String, String> = if (!enabled) emptyMap() else
        runCatching { Community.cachedUpdates(ctx, libraries).mapValues { it.value.second.version } }.getOrDefault(emptyMap())

    /**
     * The browser's way back from a sign-in ([moe.shiomi.hometint.app.ui.SignInReturnActivity]): traded for a session
     * by [Community.finishLogin]. Null with the community switched off: the link is then ignored.
     */
    @WorkerThread
    fun finishSignIn(ctx: Context, request: String, code: String): Community.LoginResult? = if (!enabled) null else
        Community.finishLogin(ctx, request, code)

    /**
     * The catalogs [libraries] came from, fetched again (each only re-sent when it changed), for LibraryUpdates' daily
     * check. Nothing with the community switched off.
     */
    @WorkerThread
    fun refreshCatalogs(ctx: Context, libraries: List<LibraryRef>) {
        if (!enabled) return
        for (source in Community.sourcesFor(ctx, libraries)) {
            runCatching { Community.catalog(ctx, source) }.onFailure { android.util.Log.w("HomeTint", "community: catalog unavailable", it) }
        }
    }

    /** Libraries from a catalog with a newer version in its last copy: id -> the source and its entry there. */
    @WorkerThread
    fun newerVersions(ctx: Context, libraries: List<LibraryRef>): Map<String, Pair<String, Community.Entry>> = if (!enabled) emptyMap() else
        runCatching { Community.cachedUpdates(ctx, libraries) }.getOrDefault(emptyMap())

    /** Where entry [community]'s zip was downloaded from, for the library installed from it (null: the build's own source). */
    fun downloadedFrom(ctx: Context, community: String): String? = Community.downloadedFrom(ctx, community)

    /** Whether library [lib] came from the same source as entry [community]'s zip, downloaded last. */
    fun sameSource(ctx: Context, lib: LibraryRef, community: String): Boolean = lib.communitySource == Community.downloadedFrom(ctx, community)

    /** Entry [e]'s zip from [source], its size and SHA-256 checked against the catalog; null with the community off. */
    @WorkerThread
    fun download(ctx: Context, source: String, e: Community.Entry): java.io.File? = if (!enabled) null else Community.download(ctx, source, e) { }

    /** Whether downloading [e] over a [metered] network is asked about first ([Community.asksFirst]). */
    fun asksFirst(ctx: Context, e: Community.Entry, metered: () -> Boolean): Boolean = enabled && Community.asksFirst(ctx, e, metered)

    /** The newer version of library [libraryId], if it is to be asked about before [downloadUpdate] ([Community.asksFirst]): its source and entry. */
    fun updateToAsk(ctx: Context, libraryId: String): Pair<String, Community.Entry>? = if (!enabled) null else
        runCatching { Community.cachedUpdates(ctx, Store.config.libraries)[libraryId]?.takeIf { (_, e) -> Community.asksFirst(ctx, e) } }.getOrNull()

    /**
     * The newer version of library [libraryId] downloaded (size and SHA-256 checked) and ready for the import preview,
     * which shows it before anything is installed: the intent that opens it, or null if it couldn't be downloaded.
     */
    @WorkerThread
    fun downloadUpdate(ctx: Context, libraryId: String): Intent? = if (!enabled) null else runCatching {
        val (source, e) = Community.cachedUpdates(ctx, Store.config.libraries)[libraryId] ?: return null
        val f = Community.download(ctx, source, e) { }
        ImportPreviewActivity.intent(ctx, Community.uriOf(ctx, f), e.name, e.id)
    }.getOrNull()
}

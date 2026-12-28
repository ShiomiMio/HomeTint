// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.server

import moe.shiomi.hometint.format.Json
import moe.shiomi.hometint.format.LibraryInfo
import moe.shiomi.hometint.format.LocalText
import moe.shiomi.hometint.format.asObject
import moe.shiomi.hometint.format.bestEffort
import moe.shiomi.hometint.format.bool
import moe.shiomi.hometint.format.int
import moe.shiomi.hometint.format.list
import moe.shiomi.hometint.format.long
import moe.shiomi.hometint.format.obj
import moe.shiomi.hometint.format.str
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/** A published library: its info as the zip states it, who uploaded it, and its files. */
data class Library(
    val id: String,
    val owner: String,
    val ownerId: Long,
    val name: String,
    val author: String,
    val description: String,
    val translations: Map<String, LocalText>,
    val license: String,
    val homepage: String?,
    val version: String,
    val mono: Int,
    val color: Int,
    val size: Long,
    val sha256: String,
    /** Preview image files (up to four, cover first), served from /files/. */
    val previews: List<String>,
    /** What each preview is: "cover", "color" or "mono" (empty for libraries from before it was kept: see [kind]). */
    val previewKinds: List<String> = emptyList(),
    val created: Long,
    val updated: Long,
    val hidden: Boolean = false,
    /** Only its uploader sees it, until [expires] (ms); then it is deleted. */
    val private: Boolean = false,
    val expires: Long = 0,
    /**
     * Since when it is private (ms; 0 for a library made private before this was kept), and how long it was private
     * before that: its private time adds up, [ServerConfig.privateDays] in all.
     */
    val privateSince: Long = 0,
    val privateUsed: Long = 0,
    /** Its icons' fingerprint ([Validator.print]): the same pictures in another zip are the same content to moderation. */
    val print: String = "",
    /** Its uploader takes no wishes for it ([Wish]). */
    val wishesOff: Boolean = false,
    /** Its uploader takes no feedback on it ([Feedback]). */
    val feedbackOff: Boolean = false,
) {
    /** What preview [i] is; for libraries from before that was kept, what the library holds (a guess the server fills in at start). */
    fun kind(i: Int): String = previewKinds.getOrNull(i) ?: if (color == 0) "mono" else "color"
}

/**
 * [byId]: the reporter's GitHub user number (0 in reports from before it was kept); [counts]: towards hiding by itself.
 * [library]: what is reported, a library's id, "user:<number>" for a user's display name ([subject]: the name as it was
 * then), or "avatar:<number>:<sha>" for a picture of theirs ([Store.avatarKey]; [subject]: its SHA-256).
 */
data class Report(val library: String, val by: String, val reason: String, val note: String, val at: Long, val byId: Long = 0, val counts: Boolean = true, val subject: String = "")

/** Something a user did that an admin should know of when looking at the account ([kind] "reupload", "unsafe" or "rate"). */
data class Incident(val userId: Long, val kind: String, val at: Long)

/**
 * Content [sha] (icons' fingerprint [print]) its uploader [userId] deleted while it was hidden, before anyone decided,
 * [at]: sent again (by anyone), it is hidden again for the admin it never reached.
 */
private data class Withdrawn(val sha: String, val print: String, val userId: Long, val at: Long)

/**
 * The zip of a library its uploader deleted, replaced with a new version, let expire or deleted with their account ([why]
 * "deleted", "replaced", "expired", "account"), kept [at] that time for admins (a report, an appeal or a legal request
 * may need what was there) and deleted 30 days later: never shown or published again.
 */
data class KeptCopy(val sha: String, val library: String, val name: String, val ownerId: Long, val why: String, val at: Long, val size: Long)

/** Reporters ("#<user number>", or a name for reports from before numbers were kept) an admin overruled, last [at]. */
private data class Overruled(val reporters: Set<String>, val at: Long)

/**
 * A signed-in user's session; only its hash is kept. [seasoned]: the GitHub account was older than a month when signing
 * in (its reports count towards hiding). [hosting]: signed in from a data centre's network (only that is kept, never
 * the address); [created]: when.
 */
data class Session(val hash: String, val login: String, val userId: Long, val expires: Long, val seasoned: Boolean = false, val hosting: Boolean = false, val created: Long = 0)

/** What an admin did, kept a year: [admin] (their user number), [action], on [target] (a library, decision or user). */
data class AdminAction(val at: Long, val admin: Long, val action: String, val target: String)

/**
 * One way to support a user, shown with their libraries: [kind] "code" (a payment code: [value] is its picture's
 * SHA-256, the file code-<value>.png), "qr" (a payment code kept as its text, [value], drawn again where it is shown),
 * "address" (on a chain) or "page" (https); [label] names it.
 */
data class SupportEntry(val kind: String, val label: String, val value: String)

/**
 * A moderation decision a person (an admin) took: [kind] "library" (library [library], named [name] then, taken down)
 * or "account" (the user banned); [userId] / [login] whom it concerns; [rule] the community rule broken (a report
 * reason, or "repeated"); [note] what the admin told them; [at]. The user may appeal once ([appeal], [appealedAt]) and
 * the answer is final: [status] "pending", "upheld" or "overturned" ([answer], [answeredAt]); "" before any appeal (an
 * admin may still reverse it). [gone]: when the user deleted their account (an account ban then keeps only its rule and
 * dates, for a year).
 */
data class Decision(
    val id: String, val kind: String, val userId: Long, val login: String, val library: String, val name: String,
    val rule: String, val note: String, val at: Long, val appeal: String = "", val appealedAt: Long = 0,
    val status: String = "", val answer: String = "", val answeredAt: Long = 0, val gone: Long = 0,
    /** A library's content when it was taken down (the same bytes are not accepted again while the decision stands). */
    val sha: String = "",
    /** And its icons' fingerprint ([Library.print]): the same pictures in another zip are not accepted either. */
    val print: String = "",
    /** Kinds "review" and "reply": the review removed ([Review.id]), or whose answer was; [library] is the library it was about. */
    val review: String = "",
) {
    /** Not reversed: a library stays taken down, an account banned. */
    val standing get() = status != "overturned"

    companion object {
        /** What decisions are about: anything else in a state file is not one. */
        val KINDS = setOf("library", "account", "name", "review", "reply")
    }
}

/**
 * A way to reach an author about their libraries, shown on their page: [kind] "email" (an address) or "link" (an https
 * page); [label] names it ("" : the address, or the page's host). A way to reach a user, as Contacts keeps it; [entry]
 * reads it (null: not one, as an old record might be).
 */
data class Contact(val kind: String, val label: String, val value: String) {
    val entry: moe.shiomi.hometint.format.Contacts.Entry? get() = moe.shiomi.hometint.format.Contacts.entry(kind, label, value)
}

/**
 * A review of library [library] by user [userId] ([login] then): [up] recommends it, [text] (may be empty) says why. Shown
 * to everyone under its writer's name, or as anonymous ([anonymous]): the server still knows who wrote it, for moderation
 * (admins see it), and never shows it to anyone else. [version]: the library's version then. [hidden]: reported by enough
 * users, not shown until an admin looked at it; [removedBy]: the decision by which an admin removed it (kept, not shown,
 * shown again if the decision is reversed). One a user and library; written anew, [edited].
 */
data class Review(
    val id: String, val library: String, val userId: Long, val login: String, val up: Boolean, val text: String,
    val anonymous: Boolean, val at: Long, val edited: Long = 0, val version: String = "", val hidden: Boolean = false,
    val removedBy: String = "",
    /**
     * The library author's one answer ([repliedAt], written anew [replyEdited]); the writer of the review can't answer
     * it. [replyHidden]: reported by enough users, not shown until an admin looked at it; [replyRemovedBy]: the decision
     * by which an admin removed it (kept, shown again if the decision is reversed).
     */
    val reply: String = "", val repliedAt: Long = 0, val replyEdited: Long = 0, val replyHidden: Boolean = false,
    val replyRemovedBy: String = "",
) {
    /** Shown to everyone (and counted in the library's ratings). */
    val shown: Boolean get() = !hidden && removedBy.isEmpty()

    /** There is an answer, shown to everyone who sees the review. */
    val replyShown: Boolean get() = reply.isNotEmpty() && !replyHidden && replyRemovedBy.isEmpty()
}

/**
 * A copy of review [review], kept after its writer deleted it ([at]): admins only see it, for [Store.DELETED_KEEP_MS],
 * so that what was reported can still be looked at; then it goes. Gone at once with its library.
 */
data class DeletedReview(val review: Review, val at: Long)

/**
 * User [userId] ([login]) asked by the site owner to be an admin on [invited]; [accepted] when they agreed (0: not yet).
 * Admin powers need both: the owner asks, the person agrees.
 */
data class Appointment(val userId: Long, val login: String, val invited: Long, val accepted: Long = 0)

/**
 * What a user set about themselves (by GitHub user id): [name], the name shown for them (their GitHub user name
 * when empty); [support], ways people can support them, shown with their libraries; [deleteAt], when the account is
 * to be deleted (0: not asked); [bio], a few lines about them; [contacts], how to reach them (all of it public, and
 * only what they chose to give); the picture shown for them ([avatar] and what goes with it).
 */
data class Profile(
    val userId: Long, val login: String, val support: List<SupportEntry> = emptyList(), val deleteAt: Long = 0, val name: String = "",
    /** The profile's text ([text]) was reported by enough users: not shown until an admin looked at it. */
    val nameHidden: Boolean = false,
    val bio: String = "",
    val contacts: List<Contact> = emptyList(),
    /** The picture they chose to be shown with: "" their GitHub one, "custom" one they uploaded, "none" their initial only. */
    val avatar: String = "",
    /** The copy kept of their GitHub picture (its file's SHA-256: avatar-<sha>.png; "" none), and when it was last fetched or tried (0: never). */
    val githubAvatar: String = "",
    val githubAvatarAt: Long = 0,
    /** The picture they uploaded (SHA-256; "" none). */
    val customAvatar: String = "",
    /** An admin removed their picture: none is shown, nor can one be uploaded, until an admin allows it again. */
    val avatarLocked: Boolean = false,
    /** Their picture was reported by enough users: not shown until an admin looked at it. */
    val avatarHidden: Boolean = false,
    /**
     * The decision (its id) by which an admin removed the profile's text: kept, not shown while that text stays as it is
     * (written anew, the new text shows; the decision reversed, this one shows again). Moderation hides; it deletes nothing.
     */
    val removedBy: String = "",
) {
    /**
     * What reports of the profile are about: its name, bio, contacts and ways to support as they are now (a payment code's
     * text or picture can carry the same as a name can).
     */
    val text: String get() = listOf(name, bio, contacts.joinToString("\n") { it.label + " " + it.value },
        support.joinToString("\n") { it.label + " " + if (it.kind == "code") "code-" + it.value.take(12) else it.value }).filter { it.isNotEmpty() }.joinToString("\n")

    /** [text] isn't shown to others: hidden for reports, or removed by an admin. */
    val textHidden: Boolean get() = nameHidden || removedBy.isNotEmpty()

    /** The picture their choice points at (its SHA-256; "" none), whether or not it may be shown. */
    val picture: String get() = when (avatar) {
        "custom" -> customAvatar
        "none" -> ""
        else -> githubAvatar
    }

    /** Nothing in it worth keeping. */
    val empty: Boolean get() = support.isEmpty() && deleteAt == 0L && name.isEmpty() && bio.isEmpty() && contacts.isEmpty() && avatar.isEmpty() &&
        githubAvatar.isEmpty() && githubAvatarAt == 0L && customAvatar.isEmpty() && !avatarLocked && !avatarHidden && removedBy.isEmpty()
}

/**
 * Library [library] comes from the latest release of GitHub repository [repoId] ([repo], "owner/name" when linked or
 * last seen), owned by user [userId]: the server fetches the release's library zip and publishes it as a new version.
 * [release] / [asset]: the release and file last taken; [etag]: GitHub's tag for that answer (asked again with it, an
 * unchanged release costs nothing); [checked]: when last asked; [error]: why the last try failed ("" : it didn't).
 */
data class RepoLink(
    val library: String, val userId: Long, val repoId: Long, val repo: String, val release: Long = 0, val asset: Long = 0,
    val tag: String = "", val etag: String = "", val checked: Long = 0, val error: String = "", val since: Long = 0,
    /** A release that failed (the checks, the version…): not fetched again until the repository has another. */
    val failedRelease: Long = 0, val failedAsset: Long = 0,
)

/**
 * Everything the server keeps, in [dir]: state.json (libraries, reports, sessions) written whole and atomically on
 * every change (likes, keeps, follows and download counts: within [SOON_MS], several in one write; [flush] writes them
 * at once), and files/ with the zips (named by SHA-256, byte for byte what was uploaded) and previews. Small
 * communities only need this; all access is synchronized.
 */
class Store(private val dir: File) {
    val files = File(dir, "files").apply { mkdirs() }
    /** The zips of [KeptCopy]s (not served: outside [files]). */
    val kept = File(dir, "kept").apply { mkdirs() }
    private val stateFile = File(dir, "state.json")
    private val spareFile = File(dir, "state.json.bak")
    private val libraries = LinkedHashMap<String, Library>()
    private val reports = ArrayList<Report>()
    // (In the order they were made: of one user's made in the same millisecond, the earlier is the older.)
    private val sessions = LinkedHashMap<String, Session>()
    /** Library id -> the user ids that like it (only the count is ever shown). */
    private val likes = HashMap<String, MutableSet<Long>>()
    /** User id -> the libraries they keep (private to them). */
    private val favorites = HashMap<Long, LinkedHashSet<String>>()
    private val profiles = HashMap<Long, Profile>()
    private val decisions = ArrayList<Decision>()
    private val incidents = ArrayList<Incident>()
    private val audit = ArrayList<AdminAction>()
    /** Content deleted by its uploader while hidden, before anyone decided. */
    private val withdrawn = ArrayList<Withdrawn>()
    private val keptCopies = ArrayList<KeptCopy>()
    /**
     * Reporters an admin overruled (found nothing wrong where they reported something), by what they reported and its
     * content then ([overruleKey]): their reports of that same content don't count towards hiding it again.
     */
    private val overruled = HashMap<String, Overruled>()
    /** Follower's user id -> the authors (user ids) they follow (others only ever see how many follow an author). */
    private val follows = HashMap<Long, LinkedHashSet<Long>>()
    /** Library id -> its downloads in all; and by day (days since 1970, the last [DOWNLOAD_DAYS]). */
    private val downloads = HashMap<String, Long>()
    private val downloadDays = HashMap<String, HashMap<Long, Int>>()
    /** Review id -> review ([Review]). */
    private val reviews = LinkedHashMap<String, Review>()
    /**
     * Library id -> the users who downloaded it signed in (any version): who may review it. Kept while the library is
     * there; a deleted account leaves it.
     */
    private val downloaders = HashMap<String, HashSet<Long>>()
    /** Library id -> likes given less those taken back, by day; author's user id -> follows less unfollows, by day ([STATS_DAYS]). */
    private val likeDays = HashMap<String, HashMap<Long, Int>>()
    private val followDays = HashMap<Long, HashMap<Long, Int>>()
    /** Author's user id -> when they last looked at the reviews of their libraries (the newer ones are new to them). */
    private val reviewsSeen = HashMap<Long, Long>()
    /** Review id -> the copy of a review its writer deleted ([DeletedReview]). */
    private val deletedReviews = LinkedHashMap<String, DeletedReview>()
    /** Reviewer's user id -> when they last looked at the answers to their reviews. */
    private val repliesSeen = HashMap<Long, Long>()
    /** User id -> their appointment as an admin by the site owner ([Appointment]). */
    private val appointments = LinkedHashMap<Long, Appointment>()
    /** Wish id -> wish ([Wish]), in the order they were made. */
    private val wishes = LinkedHashMap<String, Wish>()
    /** Wisher's user id -> when they last looked at their wishes; author's -> when they last looked at those they received. */
    private val wishesSeen = HashMap<Long, Long>()
    /** Feedback id -> feedback ([Feedback]), in the order it was written. */
    private val feedback = LinkedHashMap<String, Feedback>()
    /** Writer's user id -> when they last looked at their feedback; author's -> when they last looked at what they received. */
    private val feedbackSeen = HashMap<Long, Long>()
    private val inboxSeen = HashMap<Long, Long>()
    private val poolSeen = HashMap<Long, Long>()
    /** Library id -> the GitHub repository it comes from. */
    private val repos = HashMap<String, RepoLink>()
    /**
     * Accounts deleted while the server runs, until they sign in again: no profile is made for them meanwhile (a picture
     * fetched in the background, or any change begun before the deletion, can't bring a deleted account's data back).
     */
    private val deleted = HashSet<Long>()
    private val random = SecureRandom()

    init {
        dir.mkdirs()
        val state = stateFile.takeIf { it.isFile }?.let { runCatching { Json.obj(it.readBytes()) }.getOrNull() }
        // (Missing or broken, with a spare from the change before: that one; neither readable but there: stop, not start empty.)
        val spare = if (state == null) spareFile.takeIf { it.isFile }?.let { runCatching { Json.obj(it.readBytes()) }.getOrNull() } else null
        if (state == null && spare == null && (stateFile.isFile || spareFile.isFile)) error("state.json is not readable")
        (state ?: spare)?.let(::load)
    }

    @Synchronized
    fun all(): List<Library> = libraries.values.toList()

    @Synchronized
    fun get(id: String): Library? = libraries[id]

    @Synchronized
    fun byOwner(login: String): List<Library> = libraries.values.filter { it.owner.equals(login, ignoreCase = true) }

    /**
     * The libraries of GitHub user [userId] (by number: a user name can change hands); libraries from before user
     * numbers were kept count by [login].
     */
    @Synchronized
    fun byOwnerId(userId: Long, login: String): List<Library> =
        libraries.values.filter { it.ownerId == userId || (it.ownerId == 0L && it.owner.equals(login, ignoreCase = true)) }

    /**
     * A user's GitHub name changed (seen at sign-in): everything that names them has the new one, so they are found by it
     * (followed, asked to be an admin) and not by the old one, which someone else may have by now.
     */
    @Synchronized
    fun renameOwner(userId: Long, login: String) {
        if (userId == 0L) return
        var changed = false
        fun <K, V> rename(map: MutableMap<K, V>, whose: (V) -> Long, name: (V) -> String, renamed: (V) -> V) {
            for (e in map.entries) {
                if (whose(e.value) == userId && name(e.value) != login) {
                    e.setValue(renamed(e.value))
                    changed = true
                }
            }
        }
        rename(libraries, { it.ownerId }, { it.owner }) { it.copy(owner = login) }
        rename(profiles, { it.userId }, { it.login }) { it.copy(login = login) }
        rename(reviews, { it.userId }, { it.login }) { it.copy(login = login) }
        rename(appointments, { it.userId }, { it.login }) { it.copy(login = login) }
        // (Their other phones and browsers, signed in under the old name: they would write it into the profile again.)
        rename(sessions, { it.userId }, { it.login }) { it.copy(login = login) }
        decisions.replaceAll {
            // (Without a name: an account that was deleted.)
            if (it.userId != userId || it.login.isEmpty() || it.login == login) it else it.copy(login = login).also { changed = true }
        }
        if (changed) save()
    }

    /**
     * Who goes by GitHub user name [login] now, of those the server knows ([people]): a name given up and taken by someone
     * else is with whoever signed in under it last. Null when nobody has it, or that can't be told.
     */
    @Synchronized
    fun holder(login: String): Long? {
        val named = people().filterValues { it.isNotEmpty() && it.equals(login, ignoreCase = true) }.keys
        if (named.size < 2) return named.firstOrNull()
        return sessions.values.filter { it.userId in named }.maxByOrNull { it.created }?.userId
    }

    @Synchronized
    fun bySha(sha: String): Library? = libraries.values.firstOrNull { it.sha256 == sha }

    /**
     * The libraries holding content [sha]: one public one at most, and private copies of others (an upload identical to
     * someone's private library is taken, not refused, so no one learns what others keep privately).
     */
    @Synchronized
    fun withSha(sha: String): List<Library> = libraries.values.filter { it.sha256 == sha }

    @Synchronized
    fun put(l: Library) {
        libraries[l.id] = l
        save()
    }

    /** Changes library [id] as [change] says, on what it is at this moment; the result, or null if it is gone. */
    @Synchronized
    fun update(id: String, change: (Library) -> Library): Library? {
        val l = libraries[id] ?: return null
        val n = change(l)
        if (n != l) {
            libraries[id] = n
            save()
        }
        return n
    }

    /**
     * User [userId] ([login]) signed in: libraries and decisions from before user numbers were kept become theirs by
     * number, and a ban they left behind by deleting the account is theirs again in full (it no longer runs out).
     */
    @Synchronized
    fun returned(userId: Long, login: String) {
        var changed = false
        for (l in libraries.values.toList()) {
            if (l.ownerId == 0L && l.owner.equals(login, ignoreCase = true)) {
                libraries[l.id] = l.copy(ownerId = userId)
                changed = true
            }
        }
        for (i in decisions.indices) {
            val x = decisions[i]
            val n = when {
                x.userId == 0L && x.login.isNotEmpty() && x.login.equals(login, ignoreCase = true) -> x.copy(userId = userId)
                x.userId == userId && x.kind == "account" && x.gone > 0 -> x.copy(gone = 0, login = login)
                else -> x
            }
            if (n !== x) {
                decisions[i] = n
                changed = true
            }
        }
        if (changed) save()
    }

    /**
     * Moves [files] (temporary file -> name, each already on the disk: [sync]) into files/ and puts [lib] in, replacing
     * [replace] ([Store.replace]) when given, in one step: a file another library holds at that moment, and so isn't
     * moved in again, can't be deleted with that library before this one holds it too. [onto]: as for [Store.replace].
     * The library as kept, or null when [replace] went meanwhile.
     */
    @Synchronized
    fun publish(files: List<Pair<File, String>>, lib: Library, replace: Library?, onto: (Library) -> Library = { lib }): Library? {
        for ((tmp, name) in files) {
            val f = File(this.files, name)
            if (f.exists()) tmp.delete() else Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.ATOMIC_MOVE)
        }
        sync(this.files)
        if (replace != null) return replace(replace, lib, onto)
        libraries[lib.id] = lib
        save()
        return lib
    }

    /**
     * Removes [id] and the files no other library uses (its likes and its place in favourites too); its zip kept for admins
     * a while ([KeptCopy], [why]).
     */
    @Synchronized
    fun remove(id: String, why: String = "deleted"): Library? {
        val l = libraries.remove(id) ?: return null
        keep(l, why)
        // (Hidden and not decided yet: remembered, however it went, so sending it again doesn't clear the case.)
        if (l.hidden && libraryBan(id) == null) noteWithdrawn(l.sha256, l.print, l.ownerId)
        reports.removeAll { it.library == id }
        likes.remove(id)
        downloads.remove(id)
        downloadDays.remove(id)
        likeDays.remove(id)
        downloaders.remove(id)
        val gone = (reviews.values.filter { it.library == id }.map { it.id } + deletedReviews.values.filter { it.review.library == id }.map { it.review.id }).toSet()
        reviews.keys.removeAll(gone)
        deletedReviews.keys.removeAll(gone)
        reports.removeAll { reviewOf(it.library) in gone }
        dropWishes { it.library == id }
        dropFeedback { it.library == id }
        repos.remove(id)
        favorites.values.forEach { it.remove(id) }
        save()
        val used = libraries.values.flatMap { listOf("${it.sha256}.zip") + it.previews }.toSet()
        (listOf("${l.sha256}.zip") + l.previews).filter { it !in used }.forEach { File(files, it).delete() }
        return l
    }

    /**
     * A new version [new] of [old] (same id): its likes and places in favourites stay, its reports go (they were about
     * the old content), and the old files no other library uses are deleted. A library taken down gets no new version
     * ([Rejected] "taken_down"): its decision stays with the content it was about. [onto]: [new] made from the library as
     * it is at this moment (who sees it may have changed since [old] was read; it may refuse by throwing).
     */
    @Synchronized
    fun replace(old: Library, new: Library, onto: (Library) -> Library = { new }): Library? {
        // (The library as it is at this moment, not as it was when the new version began to arrive: hidden meanwhile, it
        // stays so; deleted or taken down meanwhile, the new version is not kept.)
        val current = libraries[new.id]
        fun drop() {
            val used = libraries.values.flatMap { listOf("${it.sha256}.zip") + it.previews }.toSet()
            (listOf("${new.sha256}.zip") + new.previews).filter { it !in used }.forEach { File(files, it).delete() }
        }
        if (current == null || decisions.any { it.kind == "library" && it.library == new.id && it.standing }) {
            drop()
            if (current == null) return null
            throw Rejected("taken_down", 403)
        }
        val next = try {
            onto(current)
        } catch (e: Rejected) {
            drop()
            throw e
        }
        val kept = next.copy(hidden = next.hidden || current.hidden, wishesOff = current.wishesOff, feedbackOff = current.feedbackOff)
        libraries[kept.id] = kept
        // (A hidden library's reports stay for the admin who decides on it.)
        if (!kept.hidden) reports.removeAll { it.library == kept.id }
        listOf(old, current).distinctBy { it.sha256 }.filter { it.sha256 != kept.sha256 }.forEach { keep(it, "replaced") }
        // (Other icons than those hidden and not decided yet: the hidden ones are known if they come again, in this library
        // or another. Not as withdrawn by the uploader, whose case stays open with this library.)
        if (current.hidden && current.sha256 != kept.sha256 && (current.print.isEmpty() || current.print != kept.print)) {
            noteWithdrawn(current.sha256, current.print, 0)
        }
        save()
        val used = libraries.values.flatMap { listOf("${it.sha256}.zip") + it.previews }.toSet()
        (listOf("${old.sha256}.zip", "${current.sha256}.zip") + old.previews + current.previews).distinct().filter { it !in used }.forEach { File(files, it).delete() }
        return kept
    }

    /** [l]'s zip linked (or copied) into [kept] and recorded (saved by the caller), before its file may be deleted. */
    private fun keep(l: Library, why: String, now: Long = System.currentTimeMillis()) {
        val from = File(files, "${l.sha256}.zip")
        val to = File(kept, "${l.sha256}.zip")
        if (!to.exists()) {
            if (!from.isFile) return
            runCatching { java.nio.file.Files.createLink(to.toPath(), from.toPath()) }
                .recoverCatching { from.copyTo(to) }
                .onFailure { to.delete(); return }
        }
        keptCopies += KeptCopy(l.sha256, l.id, l.name, l.ownerId, why, now, l.size)
    }

    /** What the copies kept of user [userId]'s libraries take. */
    @Synchronized
    fun keptBytes(userId: Long): Long = keptCopies.filter { it.ownerId == userId }.distinctBy { it.sha }.sumOf { it.size }

    /** The kept copies, newest first. */
    @Synchronized
    fun keptCopies(): List<KeptCopy> = keptCopies.sortedByDescending { it.at }

    /** Kept zip [sha], while a copy is kept; null otherwise. */
    @Synchronized
    fun keptFile(sha: String): File? = File(kept, "$sha.zip").takeIf { f -> keptCopies.any { it.sha == sha } && f.isFile }

    /** Forgets the copies kept before [before] and deletes their zips (the files of copies still kept stay). */
    @Synchronized
    fun pruneKept(before: Long) {
        if (!keptCopies.removeAll { it.at < before }) return
        save()
        val still = keptCopies.map { it.sha }.toSet()
        kept.listFiles().orEmpty().filter { it.name.removeSuffix(".zip") !in still }.forEach { it.delete() }
    }

    /**
     * Content [sha] (fingerprint [print]) was hidden (reports, an admin) and its uploader [userId] deleted it before anyone
     * decided.
     */
    @Synchronized
    fun withdraw(sha: String, print: String = "", userId: Long = 0, now: Long = System.currentTimeMillis()) {
        noteWithdrawn(sha, print, userId, now)
        save()
    }

    private fun noteWithdrawn(sha: String, print: String, userId: Long, now: Long = System.currentTimeMillis()) {
        withdrawn.removeAll { it.sha == sha }
        withdrawn += Withdrawn(sha, print, userId, now)
    }

    /**
     * Whether content [sha], or other content with the same icons ([print]), was deleted by its uploader while hidden:
     * sent again, it is hidden again for the admin.
     */
    @Synchronized
    fun wasWithdrawn(sha: String, print: String = ""): Boolean = withdrawn.any { it.sha == sha || (print.isNotEmpty() && it.print == print) }

    /** Forgets content withdrawn before [before]; and who withdrew it, once that is before [forgetWhoBefore]. */
    @Synchronized
    fun pruneWithdrawn(before: Long, forgetWhoBefore: Long = before) {
        var changed = withdrawn.removeAll { it.at < before }
        for (i in withdrawn.indices) {
            val w = withdrawn[i]
            if (w.userId != 0L && w.at < forgetWhoBefore) {
                withdrawn[i] = w.copy(userId = 0)
                changed = true
            }
        }
        if (changed) save()
    }

    /**
     * Whether user [userId] has a case open or just closed against them, since [since]: a library of theirs hidden and not
     * decided yet, one taken down (and not reversed), or one hidden that they deleted before anyone decided. Their new
     * uploads wait for an admin meanwhile.
     */
    @Synchronized
    fun underReview(userId: Long, since: Long): Boolean {
        if (userId == 0L) return false
        return libraries.values.any { it.ownerId == userId && it.hidden && decisions.none { d -> d.kind == "library" && d.library == it.id && d.standing } } ||
            decisions.any { it.kind == "library" && it.userId == userId && it.standing && it.at >= since } ||
            withdrawn.any { it.userId == userId && it.at >= since }
    }

    @Synchronized
    fun reports(): List<Report> = reports.toList()

    /**
     * Adds [r] unless that user already reported that library (or that text of a profile: written anew, it is another);
     * returns the number of different reporters whose reports of it count. [content]: what is reported as it is now (a
     * library's hash, a profile's text): a reporter an admin overruled on that same content ([dismissReports]) is kept for
     * the admin, but no longer counts towards hiding it.
     */
    @Synchronized
    fun report(r: Report, content: String = ""): Int {
        val overruledBefore = overruled[overruleKey(r.library, content)]?.reporters?.contains(reporterKey(r.byId, r.by)) == true
        val add = if (overruledBefore) r.copy(counts = false) else r
        val subject = r.subject.takeIf { ofProfile(r.library) }
        val i = reports.indexOfFirst { it.library == r.library && (subject == null || it.subject == subject) && sameReporter(it, r.byId, r.by) }
        if (i < 0) {
            reports += add
            save()
        } else if (!reports[i].counts && add.counts) {
            // (Their report that didn't count, overruled on what was there before: about what is there now, it does.)
            reports[i] = add
            save()
        }
        return reporters(r.library, subject)
    }

    /** Whether [key] is a user's profile: its reports are each about the text as it was then ([Report.subject]). */
    private fun ofProfile(key: String) = key.startsWith("user:")

    /**
     * An admin found nothing wrong with [key] (a library, a profile's text, a picture) as it is now ([content]): its reports
     * are done, and their reporters are remembered as overruled on that content, so reporting it again changes nothing.
     * (Those who reported a profile's text as it was before are overruled on that one.)
     */
    @Synchronized
    fun dismissReports(key: String, content: String, now: Long = System.currentTimeMillis()) {
        val about = reports.filter { it.library == key }.groupBy { if (!ofProfile(key) || it.subject == subject(content)) content else it.subject }
        for ((text, of) in about) {
            val by = of.map { reporterKey(it.byId, it.by) }.filter { it.isNotEmpty() }.toSet()
            if (by.isEmpty()) continue
            val k = overruleKey(key, text)
            overruled[k] = Overruled((overruled[k]?.reporters.orEmpty() + by), now)
        }
        reports.removeAll { it.library == key }
        save()
    }

    /** [dismissReports] for every picture of user [userId] that was reported. */
    @Synchronized
    fun dismissAvatarReports(userId: Long, now: Long = System.currentTimeMillis()) {
        // (Each picture's reports by that picture: its SHA-256, the key's end.)
        for (key in reports.map { it.library }.filter { it.startsWith(avatarKey(userId, "")) }.distinct()) dismissReports(key, key.substringAfterLast(':'), now)
    }

    @Synchronized
    fun pruneOverruled(before: Long) {
        if (overruled.values.removeIf { it.at < before }) save()
    }

    /** (The content by its hash: a profile's text as it was is not kept for this.) */
    private fun overruleKey(key: String, content: String) = key + "\n" + hash(content).take(32)

    private fun reporterKey(userId: Long, login: String) = if (userId > 0) "#$userId" else login.lowercase()

    /**
     * The different users whose reports of [key] count towards hiding it (a renamed user is still one); with [subject],
     * only the reports of that text.
     */
    @Synchronized
    fun reporters(key: String, subject: String? = null): Int =
        reports.filter { it.library == key && it.counts && (subject == null || it.subject == subject) }.map { reporterKey(it.byId, it.by) }.distinct().size

    private fun sameReporter(r: Report, userId: Long, login: String) =
        (userId > 0 && r.byId == userId) || (r.byId == 0L && login.isNotEmpty() && r.by.equals(login, ignoreCase = true))

    @Synchronized
    fun clearReports(id: String) {
        reports.removeAll { it.library == id }
        save()
    }

    // ---- likes, favourites, profiles ----------------------------------------------------------------------------

    @Synchronized
    fun likeCount(id: String): Int = likes[id]?.size ?: 0

    @Synchronized
    fun likedBy(userId: Long): List<String> = likes.filterValues { userId in it }.keys.toList()

    /** Sets whether [userId] likes [id]; returns the library's count. */
    @Synchronized
    fun setLike(id: String, userId: Long, on: Boolean): Int {
        val set = likes.getOrPut(id) { HashSet() }
        if (if (on) set.add(userId) else set.remove(userId)) {
            countDay(likeDays.getOrPut(id) { HashMap() }, if (on) 1 else -1)
            saveSoon(catalog = true)
        }
        if (set.isEmpty()) likes.remove(id)
        return set.size
    }

    @Synchronized
    fun favoritesOf(userId: Long): List<String> = favorites[userId]?.filter { it in libraries }.orEmpty()

    @Synchronized
    fun setFavorite(id: String, userId: Long, on: Boolean) {
        val set = favorites.getOrPut(userId) { LinkedHashSet() }
        // (Seen by its user alone: nothing made for everyone changes.)
        if (if (on) set.add(id) else set.remove(id)) saveSoon(catalog = false)
        if (set.isEmpty()) favorites.remove(userId)
    }

    @Synchronized
    fun profile(userId: Long): Profile? = profiles[userId]

    @Synchronized
    fun putProfile(p: Profile) {
        if (p.empty) profiles.remove(p.userId) else profiles[p.userId] = p
        save()
    }

    /**
     * Changes user [userId]'s profile as [change] says, on what it is at this moment (it may refuse by throwing); one is
     * made for [login] when there is none (none when [login] is null). The profile as it is now, or null.
     */
    @Synchronized
    fun changeProfile(userId: Long, login: String?, change: (Profile) -> Profile): Profile? {
        val p = profiles[userId] ?: login?.takeIf { userId !in deleted }?.let { Profile(userId, it) } ?: return null
        val n = change(p)
        if (n != profiles[userId] && !(n.empty && userId !in profiles)) putProfile(n)
        return n
    }

    /**
     * How to support the user who uploaded [l], if they said (and aren't leaving): not while their profile's text is
     * hidden or removed, nor while their account is banned (kept, and shown again as it was once that ends).
     */
    @Synchronized
    fun supportFor(l: Library): List<SupportEntry> =
        profiles[l.ownerId]?.takeIf { it.deleteAt == 0L && !it.textHidden && !banned(l.ownerId) }?.support.orEmpty()

    /** The name the user who uploaded [l] chose to be shown by ("" when none: their GitHub user name is shown). */
    @Synchronized
    fun nameFor(l: Library): String = profiles[l.ownerId]?.takeIf { !it.textHidden }?.name.orEmpty()

    /**
     * Who may fetch picture file [name] (code-<sha>.png, avatar-<sha>.png): null for anyone, else only the users whose
     * profiles name it (and admins). Held back only while moderation holds back every profile naming it: a payment code
     * while the profile's text is hidden or removed or the account banned; a picture while an admin removed it or reports
     * hide it. A file no profile names (just uploaded, or kept for reports) is anyone's, as before.
     */
    @Synchronized
    fun heldBack(name: String): Set<Long>? {
        val sha = name.substringAfter('-').substringBefore('.')
        val refs = if (name.startsWith("code-")) profiles.values.filter { p -> p.support.any { it.kind == "code" && it.value == sha } }
            else profiles.values.filter { it.githubAvatar == sha || it.customAvatar == sha }
        if (refs.isEmpty()) return null
        val held = refs.all { p ->
            if (name.startsWith("code-")) p.textHidden || banned(p.userId) else p.avatarLocked || (p.avatarHidden && p.picture == sha)
        }
        return if (held) refs.map { it.userId }.toSet() else null
    }

    /** Hides user [userId]'s profile text while it is still [text] (reported by enough people). */
    @Synchronized
    fun hideName(userId: Long, text: String) {
        val p = profiles[userId] ?: return
        if (p.text == text && !p.textHidden) {
            profiles[userId] = p.copy(nameHidden = true)
            save()
        }
    }

    /** Hides user [userId]'s picture while it is still [sha] (reported by enough people). */
    @Synchronized
    fun hideAvatar(userId: Long, sha: String) {
        val p = profiles[userId] ?: return
        if (p.picture == sha && !p.avatarHidden) {
            profiles[userId] = p.copy(avatarHidden = true)
            save()
        }
    }

    /** Forgets the reports of user [userId]'s pictures (an admin dealt with them). */
    @Synchronized
    fun clearAvatarReports(userId: Long) {
        if (reports.removeAll { it.library.startsWith(avatarKey(userId, "")) }) save()
    }

    /** Follows ([on]) or stops following author [author]; how many follow them now. */
    @Synchronized
    fun setFollow(follower: Long, author: Long, on: Boolean): Int {
        val set = follows.getOrPut(follower) { LinkedHashSet() }
        if (if (on) set.add(author) else set.remove(author)) {
            countDay(followDays.getOrPut(author) { HashMap() }, if (on) 1 else -1)
            // (Counted on the authors' lists only.)
            followsVersion++
            saveSoon(catalog = false)
        }
        if (set.isEmpty()) follows.remove(follower)
        return follows.values.count { author in it }
    }

    /** The authors [userId] follows (theirs alone to see). */
    @Synchronized
    fun following(userId: Long): List<Long> = follows[userId]?.toList().orEmpty()

    /** How many follow each author. */
    @Synchronized
    fun followerCounts(): Map<Long, Int> = follows.values.flatten().groupingBy { it }.eachCount()

    // ---- reviews, who may write them, and the figures authors see -----------------------------------------------

    @Synchronized
    fun review(id: String): Review? = reviews[id]

    @Synchronized
    fun reviews(): List<Review> = reviews.values.toList()

    /** Library [library]'s reviews, newest first (hidden and removed ones too: callers show what each may see). */
    @Synchronized
    fun reviewsOf(library: String): List<Review> = reviews.values.filter { it.library == library }.sortedByDescending { it.at }

    /** User [userId]'s review of [library], if any. */
    @Synchronized
    fun reviewBy(library: String, userId: Long): Review? = reviews.values.firstOrNull { it.library == library && it.userId == userId }

    /** The reviews user [userId] wrote, newest first. */
    @Synchronized
    fun reviewsBy(userId: Long): List<Review> = reviews.values.filter { it.userId == userId }.sortedByDescending { it.at }

    /** The reviews of libraries [ids], newest first. */
    @Synchronized
    fun reviewsOf(ids: Set<String>): List<Review> = reviews.values.filter { it.library in ids }.sortedByDescending { it.edited.coerceAtLeast(it.at) }

    /** Library [library]'s ratings shown ([shown]): (recommend, don't). */
    @Synchronized
    fun ratings(library: String): Pair<Int, Int> {
        var up = 0
        var down = 0
        for (r in reviews.values) if (r.library == library && shown(r)) if (r.up) up++ else down++
        return up to down
    }

    /**
     * Review [r] is shown to others and counted: not hidden for reports nor removed, and its writer neither banned nor
     * leaving (as their libraries; shown again when that ends).
     */
    @Synchronized
    fun shown(r: Review): Boolean = r.shown && !banned(r.userId) && (profiles[r.userId]?.deleteAt ?: 0L) == 0L

    /** Writes [r] (a new review, or one written anew), replacing that user's earlier review of that library. */
    @Synchronized
    fun putReview(r: Review) {
        reviews.values.removeIf { it.library == r.library && it.userId == r.userId && it.id != r.id }
        reviews[r.id] = r
        save()
    }

    @Synchronized
    fun changeReview(id: String, change: (Review) -> Review): Review? {
        val r = reviews[id] ?: return null
        val n = change(r)
        if (n != r) {
            reviews[id] = n
            save()
        }
        return n
    }

    /**
     * Deletes review [id]. Its writer deleting it ([keep]): a copy stays for admins ([DeletedReview]), with what was
     * reported of it, for [DELETED_KEEP_MS]; otherwise (nothing to keep) what was reported of it goes too.
     */
    @Synchronized
    fun removeReview(id: String, keep: Boolean = false, now: Long = System.currentTimeMillis()): Review? {
        val r = reviews.remove(id) ?: return null
        if (keep) deletedReviews[id] = DeletedReview(r, now) else reports.removeAll { reviewOf(it.library) == id }
        save()
        return r
    }

    @Synchronized
    fun deletedReview(id: String): DeletedReview? = deletedReviews[id]

    @Synchronized
    fun deletedReviews(): List<DeletedReview> = deletedReviews.values.toList()

    @Synchronized
    fun changeDeletedReview(id: String, change: (Review) -> Review) {
        val d = deletedReviews[id] ?: return
        val n = change(d.review)
        if (n != d.review) {
            deletedReviews[id] = d.copy(review = n)
            save()
        }
    }

    /** Drops the copies of reviews deleted before [before], and what was reported of them. */
    @Synchronized
    fun pruneDeletedReviews(before: Long) {
        val gone = deletedReviews.values.filter { it.at < before }.map { it.review.id }.toSet()
        if (gone.isEmpty()) return
        deletedReviews.keys.removeAll(gone)
        reports.removeAll { reviewOf(it.library) in gone }
        save()
    }

    /** Hides the author's answer to review [id] for reports, until an admin looks at it. */
    @Synchronized
    fun hideReply(id: String) {
        changeReview(id) { it.copy(replyHidden = true) }
    }

    private var lastStamp = 0L

    /**
     * The time for a review, an answer or a "seen" mark: the clock, yet always later than the last one handed out, so
     * that an answer written in the same millisecond as the writer's "seen" still counts as before or after it.
     */
    @Synchronized
    fun stamp(): Long = maxOf(System.currentTimeMillis(), lastStamp + 1).also { lastStamp = it }

    @Synchronized
    fun repliesSeen(userId: Long): Long = repliesSeen[userId] ?: 0L

    @Synchronized
    fun setRepliesSeen(userId: Long, at: Long) {
        if ((repliesSeen[userId] ?: 0L) < at) {
            repliesSeen[userId] = at
            saveSoon(catalog = false)
        }
    }

    /** Hides review [id] for reports, until an admin looks at it. */
    @Synchronized
    fun hideReview(id: String) {
        changeReview(id) { it.copy(hidden = true) }
    }

    /** User [userId]'s reviews and answers to reviews removed by an admin (and not reversed) since [since]. */
    @Synchronized
    fun reviewStrikes(userId: Long, since: Long): Int =
        if (userId == 0L) 0 else decisions.count { (it.kind == "review" || it.kind == "reply") && it.userId == userId && it.standing && it.at >= since }

    // ---- wishes ----------------------------------------------------------------------------------------------------

    @Synchronized
    fun wish(id: String): Wish? = wishes[id]

    /** User [userId]'s wishes, newest first (not those they withdrew). */
    @Synchronized
    fun wishesBy(userId: Long): List<Wish> = wishes.values.filter { it.userId == userId && it.state.status != "withdrawn" }.sortedByDescending { it.at }

    /** All of library [library]'s wishes, whoever they are from. */
    @Synchronized
    fun wishesFor(library: String): List<Wish> = wishes.values.filter { it.library == library }

    /** Library [library]'s wishes as its author sees them ([WishPool.rows]): those of people banned or leaving don't count. */
    @Synchronized
    internal fun wishRows(library: String): List<WishPool.Row> {
        val out = HashMap<Long, Boolean>()
        return WishPool.rows(library, wishesFor(library)) { w -> !out.getOrPut(w.userId) { banned(w.userId) || (profiles[w.userId]?.deleteAt ?: 0L) != 0L } }
    }

    /** The packages people gave with an app's name, by the name ([WishMatch.key]): what a wish by name alone may mean. */
    @Synchronized
    fun wishedNames(): Map<String, Set<String>> {
        val m = HashMap<String, MutableSet<String>>()
        for (w in wishes.values) if (w.app.isNotEmpty()) m.getOrPut(WishMatch.key(w.name)) { HashSet() } += w.app
        return m
    }

    /**
     * Adds what [make] makes of the library's and the wisher's wishes as they are at this moment (it may refuse by throwing),
     * in place of the wisher's earlier one for the same app that was turned down or removed.
     */
    @Synchronized
    fun addWish(library: String, userId: Long, make: (all: List<Wish>, mine: List<Wish>) -> Wish): Wish {
        if (library !in libraries || userId in deleted) throw Rejected("not_found", 404)
        val w = make(wishesFor(library), wishesBy(userId))
        val again = wishes.values.filter { it.library == library && it.userId == userId && (it.state.status == "declined" || it.state.status == "removed") && sameApp(it, w) }
        for (old in again) forgetWish(old)
        wishes[w.id] = w
        write()
        return w
    }

    /** [a] and [b] are for the same app, as far as can be told. */
    fun sameApp(a: Wish, b: Wish): Boolean =
        if (a.app.isNotEmpty() && b.app.isNotEmpty()) a.app == b.app else WishMatch.key(a.name) == WishMatch.key(b.name)

    /**
     * User [userId] takes back their wish [id]: gone, or, reported, kept for the admins who look at the report ([Wish.state]).
     * The wish as it was, or null when they have none such.
     */
    @Synchronized
    fun withdrawWish(id: String, userId: Long): Wish? {
        val w = wishes[id]?.takeIf { it.userId == userId && it.state.status != "withdrawn" } ?: return null
        forgetWish(w)
        write()
        return w
    }

    /** Wish [w], taken back a moment ago, is there again (not when they have wished for the same again meanwhile). */
    @Synchronized
    fun restoreWish(w: Wish) {
        if (w.library !in libraries || w.userId in deleted) throw Rejected("not_found", 404)
        if (w.state.open && wishes.values.any { it.id != w.id && it.library == w.library && it.userId == w.userId && it.state.open && sameApp(it, w) }) throw Rejected("already_wished", 409)
        wishes[w.id] = w
        write()
    }

    /** What reports against user [userId]'s wishes and feedback are filed under, those taken back and kept for a report too. */
    @Synchronized
    fun wishAndFeedbackKeys(userId: Long): List<String> =
        wishes.values.filter { it.userId == userId }.map { wishKey(it.id) } + feedback.values.filter { it.userId == userId }.map { feedbackKey(it.id) }

    private fun forgetWish(w: Wish, now: Long = System.currentTimeMillis()) {
        if (reports.any { it.library == wishKey(w.id) }) wishes[w.id] = w.copy(state = WishState("withdrawn", changed = now), batch = "", before = null)
        else wishes.remove(w.id)
    }

    /** Changes the wishes [ids] as [change] says, in one step named [batch] ([undoWishes] takes it back); how many changed. */
    @Synchronized
    fun answerWishes(ids: Collection<String>, batch: String, change: (Wish) -> WishState?): Int {
        var n = 0
        for (id in ids) {
            val w = wishes[id]?.takeIf { it.state.status != "withdrawn" } ?: continue
            val s = change(w)?.takeIf { it != w.state } ?: continue
            wishes[id] = w.copy(state = s, batch = batch, before = w.state)
            n++
        }
        if (n > 0) write()
        return n
    }

    /** The wishes of library [library] answered last by [batch] are as they were before it; how many. */
    @Synchronized
    fun undoWishes(library: String, batch: String): Int {
        if (batch.isEmpty()) return 0
        val undone = wishes.values.filter { it.library == library && it.batch == batch && it.before != null && it.state.status != "withdrawn" }
        for (w in undone) wishes[w.id] = w.copy(state = w.before ?: w.state, batch = "", before = null)
        if (undone.isNotEmpty()) write()
        return undone.size
    }

    /** Whether a new version of library [library] could grant a wish, or fix what feedback is about. */
    @Synchronized
    fun waitsForVersion(library: String): Boolean =
        wishes.values.any { it.library == library && it.state.open } || feedback.values.any { it.library == library && it.state.open && it.app.isNotEmpty() }

    /**
     * Version [version] of library [library] has icons for [after] (an app -> what its icons are), the one before had those for
     * [before]: open wishes for an app that is new, or whose icons are others now, may be granted by it ([WishState.maybe]);
     * nothing is granted until the author says so. How many.
     */
    @Synchronized
    fun detectWishes(library: String, version: String, before: Map<String, Long>, after: Map<String, Long>, now: Long = System.currentTimeMillis()): Int {
        val new = after.filter { (app, icons) -> before[app] != icons }.keys
        val known = wishedNames()
        var n = 0
        var changed = false
        for (w in wishes.values.filter { it.library == library && it.state.open }) {
            val found = WishMatch.find(w.name, w.app, new, known)
            val maybe = when {
                found != null -> MaybeGranted(version, found.app, now).also { n++ }
                // (Asked about an earlier version, and its icon is gone again: nothing to ask any more.)
                w.state.maybe != null && w.state.maybe.app !in after -> null
                else -> w.state.maybe
            }
            if (maybe == w.state.maybe) continue
            wishes[w.id] = w.copy(state = w.state.copy(maybe = maybe), batch = "", before = null)
            changed = true
        }
        if (changed) write()
        return n
    }

    @Synchronized
    fun wishesSeen(userId: Long): Long = wishesSeen[userId] ?: 0L

    @Synchronized
    fun poolSeen(userId: Long): Long = poolSeen[userId] ?: 0L

    @Synchronized
    fun setWishesSeen(userId: Long, at: Long) = seen(wishesSeen, userId, at)

    @Synchronized
    fun setPoolSeen(userId: Long, at: Long) = seen(poolSeen, userId, at)

    private fun seen(map: HashMap<Long, Long>, userId: Long, at: Long) {
        if ((map[userId] ?: 0L) >= at) return
        map[userId] = at
        saveSoon(catalog = false)
    }

    /** The wishes [which] says, gone, and what was reported of them (saved by the caller). */
    private fun dropWishes(which: (Wish) -> Boolean): Boolean {
        val gone = wishes.values.filter(which).map { it.id }
        if (gone.isEmpty()) return false
        wishes.keys.removeAll(gone.toSet())
        val keys = gone.map(::wishKey).toSet()
        reports.removeAll { it.library in keys }
        return true
    }

    /** An admin has looked at the reports of wish [id]: they are done, and a wish withdrawn meanwhile goes. False: none. */
    @Synchronized
    fun wishReviewed(id: String): Boolean {
        if (!reports.removeAll { it.library == wishKey(id) }) return false
        if (wishes[id]?.state?.status == "withdrawn") wishes.remove(id)
        write()
        return true
    }

    /** Forgets wishes answered before [answeredBefore], and withdrawn ones kept for a report since before [withdrawnBefore]. */
    @Synchronized
    fun pruneWishes(answeredBefore: Long, withdrawnBefore: Long) {
        if (dropWishes { w -> if (w.state.status == "withdrawn") w.state.changed < withdrawnBefore else !w.state.open && w.state.changed < answeredBefore }) write()
    }

    // ---- feedback on libraries ---------------------------------------------------------------------------------------

    @Synchronized
    fun feedback(id: String): Feedback? = feedback[id]

    /** What user [userId] wrote, newest first (not what they withdrew). */
    @Synchronized
    fun feedbackBy(userId: Long): List<Feedback> = feedback.values.filter { it.userId == userId && it.state.status != "withdrawn" }.sortedByDescending { it.at }

    /** What library [library]'s author sees: neither deleted nor withdrawn, nor written by people banned or leaving; open first, then newest first. */
    @Synchronized
    fun feedbackFor(library: String): List<Feedback> {
        val out = HashMap<Long, Boolean>()
        return feedback.values.filter { it.library == library && it.state.status != "removed" && it.state.status != "withdrawn" }
            .filter { f -> !out.getOrPut(f.userId) { banned(f.userId) || (profiles[f.userId]?.deleteAt ?: 0L) != 0L } }
            .sortedWith(compareByDescending<Feedback> { it.state.open }.thenByDescending { it.at })
    }

    /** Adds what [make] makes of what they wrote so far, as it is at this moment (it may refuse by throwing, or give one that is there already). */
    @Synchronized
    fun addFeedback(library: String, userId: Long, make: (mine: List<Feedback>) -> Feedback): Feedback {
        if (library !in libraries || userId in deleted) throw Rejected("not_found", 404)
        val f = make(feedbackBy(userId))
        if (feedback.putIfAbsent(f.id, f) == null) write()
        return f
    }

    /**
     * User [userId] takes back their feedback [id]: gone, or, reported, kept for the admins who look at the report. As it
     * was, or null when they have none such.
     */
    @Synchronized
    fun withdrawFeedback(id: String, userId: Long): Feedback? {
        val f = feedback[id]?.takeIf { it.userId == userId && it.state.status != "withdrawn" } ?: return null
        if (reports.any { it.library == feedbackKey(id) }) feedback[id] = f.copy(state = FeedbackState("withdrawn", changed = System.currentTimeMillis()), before = null)
        else feedback.remove(id)
        write()
        return f
    }

    /** Feedback [f], taken back a moment ago, is there again. */
    @Synchronized
    fun restoreFeedback(f: Feedback) {
        if (f.library !in libraries || f.userId in deleted) throw Rejected("not_found", 404)
        feedback[f.id] = f
        write()
    }

    /** Changes feedback [id] of library [library] as [change] says; [final]: [undoFeedback] doesn't take it back. False: there is none such. */
    @Synchronized
    fun answerFeedback(library: String, id: String, final: Boolean = false, change: (Feedback) -> FeedbackState?): Boolean {
        val f = feedback[id]?.takeIf { it.library == library && it.state.status != "withdrawn" && it.state.status != "removed" } ?: return false
        val s = change(f) ?: return false
        if (s.copy(changed = f.state.changed) == f.state) return true
        feedback[id] = f.copy(state = s, before = if (final) null else f.state)
        write()
        return true
    }

    /** Feedback [id] of library [library] is as it was before its author's last answer. False: there is nothing to undo. */
    @Synchronized
    fun undoFeedback(library: String, id: String): Boolean {
        val f = feedback[id]?.takeIf { it.library == library && it.state.status != "withdrawn" } ?: return false
        feedback[id] = f.copy(state = f.before ?: return false, before = null)
        write()
        return true
    }

    /**
     * Version [version] of library [library] has the icons [after], the one before had [before] ([detectWishes]): open feedback
     * on an app whose icons are others now may be fixed by it ([FeedbackState.maybe]); its author says whether it is.
     */
    @Synchronized
    fun detectFixes(library: String, version: String, before: Map<String, Long>, after: Map<String, Long>, now: Long = System.currentTimeMillis()) {
        var changed = false
        for (f in feedback.values.filter { it.library == library && it.state.open && it.app.isNotEmpty() }) {
            val icons = after[f.app]
            val maybe = when {
                // (Asked about an earlier version, and its icon is gone since: nothing to ask any more.)
                icons == null -> null
                icons != before[f.app] -> MaybeGranted(version, f.app, now)
                else -> f.state.maybe
            }
            if (maybe == f.state.maybe) continue
            feedback[f.id] = f.copy(state = f.state.copy(maybe = maybe), before = null)
            changed = true
        }
        if (changed) write()
    }

    /** Report [r] of what an author answered: with what the same person reported of that library before, if anything. */
    @Synchronized
    fun reportAnswer(r: Report) {
        val i = reports.indexOfFirst { it.library == r.library && sameReporter(it, r.byId, r.by) }
        if (i < 0) reports += r else reports[i] = reports[i].let { it.copy(note = (it.note + "\n" + r.note).trim().takeLast(ANSWERS_MAX)) }
        save()
    }

    @Synchronized
    fun feedbackSeen(userId: Long): Long = feedbackSeen[userId] ?: 0L

    @Synchronized
    fun inboxSeen(userId: Long): Long = inboxSeen[userId] ?: 0L

    @Synchronized
    fun setFeedbackSeen(userId: Long, at: Long) = seen(feedbackSeen, userId, at)

    @Synchronized
    fun setInboxSeen(userId: Long, at: Long) = seen(inboxSeen, userId, at)

    /** The feedback [which] says, gone, and what was reported of it (saved by the caller). */
    private fun dropFeedback(which: (Feedback) -> Boolean): Boolean {
        val gone = feedback.values.filter(which).map { it.id }
        if (gone.isEmpty()) return false
        feedback.keys.removeAll(gone.toSet())
        val keys = gone.map(::feedbackKey).toSet()
        reports.removeAll { it.library in keys }
        return true
    }

    /** An admin has looked at the reports of feedback [id]: they are done, and one withdrawn meanwhile goes. False: none. */
    @Synchronized
    fun feedbackReviewed(id: String): Boolean {
        if (!reports.removeAll { it.library == feedbackKey(id) }) return false
        if (feedback[id]?.state?.status == "withdrawn") feedback.remove(id)
        write()
        return true
    }

    /** Forgets feedback answered before [answeredBefore], and withdrawn kept for a report since before [withdrawnBefore]. */
    @Synchronized
    fun pruneFeedback(answeredBefore: Long, withdrawnBefore: Long) {
        if (dropFeedback { f -> !f.state.open && f.state.changed < (if (f.state.status == "withdrawn") withdrawnBefore else answeredBefore) }) write()
    }

    /** Notes that user [userId] downloaded library [library] signed in: they may review it. */
    @Synchronized
    fun addDownloader(library: String, userId: Long) {
        if (userId <= 0 || library !in libraries) return
        if (downloaders.getOrPut(library) { HashSet() }.add(userId)) saveSoon(catalog = false)
    }

    @Synchronized
    fun downloaded(library: String, userId: Long): Boolean = downloaders[library]?.contains(userId) == true

    /** Library [id]'s downloads by day from [from] to [to] (days since 1970), one figure a day. */
    @Synchronized
    fun downloadsByDay(id: String, from: Long, to: Long): List<Int> = (from..to).map { downloadDays[id]?.get(it) ?: 0 }

    /** Library [id]'s likes less likes taken back, by day from [from] to [to]. */
    @Synchronized
    fun likesByDay(id: String, from: Long, to: Long): List<Int> = (from..to).map { likeDays[id]?.get(it) ?: 0 }

    /** Author [userId]'s new followers less those who stopped, by day from [from] to [to]. */
    @Synchronized
    fun followsByDay(userId: Long, from: Long, to: Long): List<Int> = (from..to).map { followDays[userId]?.get(it) ?: 0 }

    @Synchronized
    fun reviewsSeen(userId: Long): Long = reviewsSeen[userId] ?: 0L

    @Synchronized
    fun setReviewsSeen(userId: Long, at: Long) {
        if ((reviewsSeen[userId] ?: 0L) < at) {
            reviewsSeen[userId] = at
            saveSoon(catalog = false)
        }
    }

    @Synchronized
    fun appointments(): List<Appointment> = appointments.values.toList()

    @Synchronized
    fun appointment(userId: Long): Appointment? = appointments[userId]

    @Synchronized
    fun putAppointment(a: Appointment) {
        appointments[a.userId] = a
        save()
    }

    @Synchronized
    fun removeAppointment(userId: Long): Appointment? = appointments.remove(userId)?.also { save() }

    /** Adds [delta] to today's figure in [days], letting days older than [STATS_DAYS] go. */
    private fun countDay(days: HashMap<Long, Int>, delta: Int) {
        val today = System.currentTimeMillis() / 86_400_000
        days.merge(today, delta, Int::plus)
        days.keys.removeIf { it <= today - STATS_DAYS }
    }

    /** [counts] more downloads (library id -> how many) on [day]; days older than [DOWNLOAD_DAYS] are let go. */
    @Synchronized
    fun addDownloads(counts: Map<String, Int>, day: Long) {
        var changed = false
        for ((id, n) in counts) {
            if (id !in libraries || n <= 0) continue
            downloads[id] = (downloads[id] ?: 0L) + n
            downloadDays.getOrPut(id) { HashMap() }.merge(day, n, Int::plus)
            changed = true
        }
        for (m in downloadDays.values) changed = m.keys.removeIf { it <= day - DOWNLOAD_DAYS } || changed
        downloadDays.values.removeIf { it.isEmpty() }
        if (changed) saveSoon(catalog = true)
    }

    @Synchronized
    fun downloadCount(id: String): Long = downloads[id] ?: 0L

    /** Library [id]'s downloads on [day] and after. */
    @Synchronized
    fun downloadsSince(id: String, day: Long): Int = downloadDays[id]?.entries?.sumOf { (d, n) -> if (d >= day) n else 0 } ?: 0

    @Synchronized
    fun repoLink(id: String): RepoLink? = repos[id]

    @Synchronized
    fun repoLinks(): List<RepoLink> = repos.values.toList()

    /** Links library [RepoLink.library] to its repository, or changes the link (only while the library is there). */
    @Synchronized
    fun putRepoLink(r: RepoLink) {
        if (r.library !in libraries) return
        if (repos[r.library] != r) {
            repos[r.library] = r
            save()
        }
    }

    /**
     * Changes the link of [r]'s library to [r] only while it is still the one [was] (the same repository, linked at the
     * same time): a link removed or linked anew during a long download is not brought back.
     */
    @Synchronized
    fun replaceRepoLink(was: RepoLink, r: RepoLink) {
        val cur = repos[was.library] ?: return
        if (cur.repoId != was.repoId || cur.since != was.since || r.library !in libraries) return
        if (cur != r) {
            repos[r.library] = r
            save()
        }
    }

    /** User number -> GitHub user name, as last seen (profiles first, then libraries). */
    @Synchronized
    fun logins(): Map<Long, String> {
        val m = HashMap<Long, String>()
        for (l in libraries.values) if (l.ownerId != 0L) m.putIfAbsent(l.ownerId, l.owner)
        for (p in profiles.values) if (p.login.isNotEmpty()) m[p.userId] = p.login
        return m
    }

    /**
     * Everyone the server knows of, by GitHub user number, with their user name as last seen ("" when only a like or a
     * follow is left of them): signed in now, or with a profile, a library, a like, a library kept, someone followed or
     * following, or a decision about them. The server keeps no list of accounts beyond this.
     */
    @Synchronized
    fun people(): Map<Long, String> {
        val m = HashMap<Long, String>()
        fun add(id: Long, login: String = "") {
            if (id == 0L) return
            if (login.isNotEmpty()) m[id] = login else m.putIfAbsent(id, "")
        }
        likes.values.forEach { set -> set.forEach { add(it) } }
        favorites.keys.forEach { add(it) }
        follows.forEach { (f, set) -> add(f); set.forEach { add(it) } }
        decisions.forEach { add(it.userId, it.login) }
        sessions.values.forEach { add(it.userId, it.login) }
        libraries.values.forEach { add(it.ownerId, it.owner) }
        profiles.values.forEach { add(it.userId, it.login) }
        reviews.values.forEach { add(it.userId, it.login) }
        wishes.values.forEach { add(it.userId) }
        feedback.values.forEach { add(it.userId) }
        appointments.values.forEach { add(it.userId, it.login) }
        return m
    }

    /** People signed in now (with a session not yet expired). */
    @Synchronized
    fun signedIn(now: Long = System.currentTimeMillis()): Int = sessions.values.filter { it.expires > now }.map { it.userId }.toSet().size

    /** How many keep library [id]. */
    @Synchronized
    fun favoriteCount(id: String): Int = favorites.values.count { id in it }

    /** Likes, libraries kept and follows, in all. */
    @Synchronized
    fun connections(): Triple<Int, Int, Int> = Triple(likes.values.sumOf { it.size }, favorites.values.sumOf { it.size }, follows.values.sumOf { it.size })

    /**
     * Admin actions, newest first, by [admin] (user number; 0: any), whose action starts with [action] and whose target
     * contains [target] ("": any): [n] at most, after the first [offset] of them.
     */
    @Synchronized
    fun auditLog(n: Int, offset: Int, admin: Long, action: String, target: String): List<AdminAction> =
        audit.asReversed().asSequence().filter { (admin == 0L || it.admin == admin) && it.action.startsWith(action) &&
            it.target.contains(target, ignoreCase = true) }.drop(offset).take(n).toList()

    @Synchronized
    fun removeRepoLink(id: String) {
        if (repos.remove(id) != null) save()
    }

    /** The GitHub user number of [login], from their profile or their libraries (0 when unknown). */
    @Synchronized
    fun userId(login: String): Long = profiles.values.firstOrNull { it.login.equals(login, ignoreCase = true) }?.userId
        ?: libraries.values.firstOrNull { it.ownerId != 0L && it.owner.equals(login, ignoreCase = true) }?.ownerId ?: 0L

    @Synchronized
    fun audit(a: AdminAction) {
        audit += a
        save()
    }

    /** The latest [n] admin actions, newest first. */
    @Synchronized
    fun auditLog(n: Int = 50): List<AdminAction> = audit.takeLast(n).reversed()

    @Synchronized
    fun pruneAudit(before: Long) {
        if (audit.removeAll { it.at < before }) save()
    }

    /** Notes [kind] about user [userId] (once a day per kind is enough to know). */
    @Synchronized
    fun addIncident(userId: Long, kind: String, now: Long = System.currentTimeMillis()) {
        if (userId == 0L || incidents.any { it.userId == userId && it.kind == kind && now - it.at < 86_400_000 }) return
        incidents += Incident(userId, kind, now)
        save()
    }

    @Synchronized
    fun incidentsOf(userId: Long, since: Long): List<Incident> = incidents.filter { it.userId == userId && it.at >= since }

    @Synchronized
    fun pruneIncidents(before: Long) {
        if (incidents.removeAll { it.at < before }) save()
    }

    /**
     * Whether content [sha] was taken down by a decision that stands; or other content with the same icons ([print]: one
     * byte changed in the zip, its info rewritten or its files renamed is still that content).
     */
    @Synchronized
    fun takenDown(sha: String, print: String = ""): Boolean = (sha.isNotEmpty() || print.isNotEmpty()) && decisions.any {
        it.kind == "library" && it.standing && ((sha.isNotEmpty() && it.sha == sha) || (print.isNotEmpty() && it.print == print))
    }

    /**
     * Fingerprints for libraries kept before they were ([Library.print], worked out from their zips by [printOf]), and
     * for the decisions about them; once, at start.
     */
    fun fillPrints(printOf: (Library) -> String) {
        val missing = synchronized(this) { libraries.values.filter { it.print.isEmpty() } }
        if (missing.isEmpty() && synchronized(this) { decisions.none { it.kind == "library" && it.print.isEmpty() } }) return
        // (Read outside the lock: a few hundred zips' directories.)
        val prints = missing.associate { it.id to printOf(it) }.filterValues { it.isNotEmpty() }
        synchronized(this) {
            var changed = false
            for ((id, p) in prints) {
                val l = libraries[id] ?: continue
                if (l.print.isEmpty()) {
                    libraries[id] = l.copy(print = p)
                    changed = true
                }
            }
            for (i in decisions.indices) {
                val d = decisions[i]
                if (d.kind != "library" || d.print.isNotEmpty()) continue
                val p = libraries[d.library]?.takeIf { it.sha256 == d.sha }?.print.orEmpty()
                if (p.isNotEmpty()) {
                    decisions[i] = d.copy(print = p)
                    changed = true
                }
            }
            if (changed) save()
        }
    }

    /** User [userId]'s display names removed (and not reversed) since [since]. */
    @Synchronized
    fun nameStrikes(userId: Long, since: Long): Int =
        if (userId == 0L) 0 else decisions.count { it.kind == "name" && it.userId == userId && it.standing && it.at >= since }

    /** The payment code pictures some profile shows (the others can go). */
    @Synchronized
    fun usedCodes(): Set<String> = profiles.values.flatMap { p -> p.support.filter { it.kind == "code" }.map { it.value } }.toSet()

    /** The pictures of people some profile points at, or reports waiting for an admin are about (the others can go). */
    @Synchronized
    fun usedAvatars(): Set<String> = (profiles.values.flatMap { listOf(it.githubAvatar, it.customAvatar) } +
        reports.mapNotNull { r -> r.library.takeIf { it.startsWith("avatar:") }?.substringAfterLast(':') }).filter { it.isNotEmpty() }.toSet()

    /** Ends every session of [userId] but the one with hash [keep]. */
    @Synchronized
    fun endSessionsOf(userId: Long, keep: String? = null) {
        if (sessions.values.removeIf { it.userId == userId && it.hash != keep }) save()
    }

    @Synchronized
    fun sessionsOf(userId: Long): List<Session> = sessions.values.filter { it.userId == userId }

    @Synchronized
    fun reportsBy(userId: Long, login: String): List<Report> = reports.filter { sameReporter(it, userId, login) }

    @Synchronized
    fun decisions(): List<Decision> = decisions.toList()

    @Synchronized
    fun decision(id: String): Decision? = decisions.firstOrNull { it.id == id }

    /** The decisions about user [userId], oldest first. */
    @Synchronized
    fun decisionsOf(userId: Long): List<Decision> = if (userId == 0L) emptyList() else decisions.filter { it.userId == userId }

    @Synchronized
    fun addDecision(d: Decision) {
        decisions += d
        save()
    }

    /** Changes decision [id] as [change] says (it may refuse by throwing), atomically; the new one, or null if none. */
    @Synchronized
    fun changeDecision(id: String, change: (Decision) -> Decision): Decision? {
        val i = decisions.indexOfFirst { it.id == id }
        if (i < 0) return null
        val d = change(decisions[i])
        decisions[i] = d
        save()
        return d
    }

    /** The standing decision taking library [id] down, if any. */
    @Synchronized
    fun libraryBan(id: String): Decision? = decisions.lastOrNull { it.kind == "library" && it.library == id && it.standing }

    /** Whether user [userId] is banned (a standing account decision; also after they deleted their account). */
    @Synchronized
    fun banned(userId: Long): Boolean = userId != 0L && decisions.any { it.kind == "account" && it.userId == userId && it.standing }

    /** User [userId]'s libraries taken down (and not reversed) since [since]. */
    @Synchronized
    fun strikes(userId: Long, since: Long): Int =
        if (userId == 0L) 0 else decisions.count { it.kind == "library" && it.userId == userId && it.standing && it.at >= since }

    /** Forgets reports made before [before] that nobody dealt with (the privacy policy keeps them a year at most). */
    @Synchronized
    fun pruneReports(before: Long) {
        if (reports.removeAll { it.at < before }) save()
    }

    /**
     * Forgets decisions no longer needed (none awaiting an answer): a ban of an account deleted before [goneBefore];
     * those reversed and answered before [before]; of the others made before [before] (they no longer count), all
     * but a library's while that library is still there, kept down by it.
     */
    @Synchronized
    fun pruneDecisions(before: Long, goneBefore: Long) {
        val changed = decisions.removeAll { x ->
            when {
                x.status == "pending" -> false
                !x.standing -> x.answeredAt < before
                x.kind == "account" -> x.gone in 1 until goneBefore
                else -> x.at < before && (x.kind != "library" || x.gone > 0 || x.library !in libraries)
            }
        }
        if (changed) save()
    }

    /** Libraries only their uploaders see whose time is over. */
    @Synchronized
    fun expired(now: Long): List<Library> = libraries.values.filter { it.private && it.expires in 1..now }

    /** Accounts whose deletion time has come. */
    @Synchronized
    fun dueDeletions(now: Long): List<Profile> = profiles.values.filter { it.deleteAt in 1..now }

    /**
     * Deletes everything about user [userId] ([login]): their libraries (and files no one else uses), likes, favourites,
     * profile and sessions; their reports stay for the libraries' sake but no longer say who made them. Decisions keep
     * only what they were for and when (and a taken-down content's hash), so that leaving and coming back clears
     * nothing: no names, notes or appeals; an appeal not yet answered is withdrawn.
     */
    @Synchronized
    fun deleteAccount(userId: Long, login: String) {
        libraries.values.filter { it.ownerId == userId || (it.ownerId == 0L && it.owner.equals(login, ignoreCase = true)) }
            .map { it.id }.forEach { remove(it, "account") }
        likes.values.forEach { it.remove(userId) }
        likes.values.removeIf { it.isEmpty() }
        favorites.remove(userId)
        // (Their reviews go as if they deleted them, a copy kept for admins for a while; who may review a library no longer
        // names them.)
        val gone = System.currentTimeMillis()
        reviews.values.filter { it.userId == userId }.forEach { deletedReviews[it.id] = DeletedReview(it, gone) }
        reviews.values.removeIf { it.userId == userId }
        downloaders.values.forEach { it.remove(userId) }
        downloaders.values.removeIf { it.isEmpty() }
        reviewsSeen.remove(userId)
        repliesSeen.remove(userId)
        dropWishes { it.userId == userId }
        dropFeedback { it.userId == userId }
        feedbackSeen.remove(userId)
        inboxSeen.remove(userId)
        wishesSeen.remove(userId)
        poolSeen.remove(userId)
        appointments.remove(userId)
        followDays.remove(userId)
        follows.remove(userId)
        follows.values.forEach { it.remove(userId) }
        follows.values.removeIf { it.isEmpty() }
        followsVersion++
        profiles.remove(userId)
        deleted += userId
        sessions.values.removeIf { it.userId == userId }
        val anonymous = reports.map { if (sameReporter(it, userId, login)) it.copy(by = "", byId = 0) else it }
        reports.clear()
        reports += anonymous
        incidents.removeAll { it.userId == userId }
        // (What an admin overruled no longer says who; content they withdrew is still recognised, no longer as theirs.)
        overruled.replaceAll { _, o -> o.copy(reporters = o.reporters - "#$userId" - login.lowercase()) }
        overruled.values.removeIf { it.reporters.isEmpty() }
        withdrawn.replaceAll { if (it.userId == userId) it.copy(userId = 0) else it }
        reports.removeAll { it.library == "user:$userId" || it.library.startsWith(avatarKey(userId, "")) }
        val now = System.currentTimeMillis()
        decisions.replaceAll {
            if (it.userId != userId) it
            else it.copy(login = "", name = "", note = "", appeal = "", answer = "", status = if (it.status == "pending") "" else it.status, gone = now)
        }
        save()
    }

    /**
     * A new session for [login]; returns the secret (kept only as a hash). A user keeps their newest [SESSIONS_PER_USER]
     * (phones and browsers): signing in again and again ends the oldest rather than filling the state.
     */
    @Synchronized
    fun newSession(login: String, userId: Long, days: Int, seasoned: Boolean = false, hosting: Boolean = false): Pair<String, Long> {
        val secret = token(32)
        val now = System.currentTimeMillis()
        val expires = now + days * 86_400_000L
        sessions.values.removeIf { it.expires < now }
        val mine = sessions.values.filter { it.userId == userId }.sortedBy { it.created }
        mine.take(maxOf(0, mine.size - (SESSIONS_PER_USER - 1)))
            .forEach { sessions.remove(it.hash) }
        sessions[hash(secret)] = Session(hash(secret), login, userId, expires, seasoned, hosting, now)
        // (Signed in again after deleting the account: a new, empty one, which may have a profile.)
        deleted -= userId
        save()
        return secret to expires
    }

    @Synchronized
    fun session(secret: String): Session? {
        val s = sessions[hash(secret)] ?: return null
        if (s.expires < System.currentTimeMillis()) {
            sessions.remove(s.hash)
            save()
            return null
        }
        return s
    }

    @Synchronized
    fun endSession(secret: String) {
        if (sessions.remove(hash(secret)) != null) save()
    }

    /** Forgets the sessions whose time is over (they were refused already; this frees what they held). */
    @Synchronized
    fun pruneSessions(now: Long = System.currentTimeMillis()) {
        if (sessions.values.removeIf { it.expires < now }) save()
    }

    /** A new library id: 12 random hex digits. */
    @Synchronized
    fun newId(): String {
        while (true) {
            val id = ByteArray(6).also(random::nextBytes).joinToString("") { "%02x".format(it) }
            if (id !in libraries) return id
        }
    }

    fun token(bytes: Int): String = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(bytes).also(random::nextBytes))

    /**
     * Moves [tmp] into files/ as [name] (replacing nothing that exists: same name = same content), its bytes on the disk
     * first and the folder's entry after: the state names only files that a power cut can't leave empty or missing.
     */
    fun keep(tmp: File, name: String) {
        val f = File(files, name)
        if (f.exists()) {
            tmp.delete()
            return
        }
        sync(tmp)
        Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.ATOMIC_MOVE)
        sync(files)
    }

    /**
     * Deletes what an upload, a fetch or a save left behind when the server stopped halfway (only the server's own
     * temporary names, and only those older than [olderThanMs]: none is still being written).
     */
    fun cleanStale(now: Long = System.currentTimeMillis(), olderThanMs: Long = 3_600_000L) {
        val stale = files.listFiles().orEmpty().filter { TEMP_FILE.matches(it.name) } + File(dir, "state.json.tmp") + File(dir, "traffic.json.tmp")
        stale.filter { it.isFile && now - it.lastModified() > olderThanMs }.forEach { it.delete() }
    }

    /**
     * Goes up with every change saved that others see (what was made from the state, such as the catalog, is made
     * again); not for one's own keeps, nor follows ([followsVersion]: the authors' lists only).
     */
    @Volatile var version = 0L
        private set
    @Volatile var followsVersion = 0L
        private set

    /** A change not saved yet ([saveSoon]). */
    private var dirty = false

    /**
     * Saves within [SOON_MS], with whatever else changes meanwhile, for changes that only count (likes, keeps, follows,
     * downloads): each a whole state.json written and synced, a burst of them is one write. A crash loses at most those
     * few seconds of them; everything else is saved before its answer goes out.
     */
    private fun saveSoon(catalog: Boolean) {
        if (catalog) version++
        if (dirty) return
        dirty = true
        flusher.schedule(Runnable { bestEffort { flush() } }, SOON_MS, java.util.concurrent.TimeUnit.MILLISECONDS)
    }

    /** Writes the changes [saveSoon] holds now (the server stopping). */
    @Synchronized
    fun flush() {
        if (dirty) write()
    }

    private fun save() {
        version++
        write()
    }

    private fun write() {
        dirty = false
        val now = System.currentTimeMillis()
        val o = linkedMapOf<String, Any?>(
            "version" to 1,
            "libraries" to libraries.values.map(::libraryJson),
            "reports" to reports.map { mapOf("library" to it.library, "by" to it.by, "byId" to it.byId, "counts" to it.counts, "reason" to it.reason, "note" to it.note, "at" to it.at, "subject" to it.subject) },
            "incidents" to incidents.map { mapOf("user" to it.userId, "kind" to it.kind, "at" to it.at) },
            "withdrawn" to withdrawn.map { mapOf("sha" to it.sha, "print" to it.print, "user" to it.userId, "at" to it.at) },
            "kept" to keptCopies.map { mapOf("sha" to it.sha, "library" to it.library, "name" to it.name, "owner" to it.ownerId, "why" to it.why, "at" to it.at, "size" to it.size) },
            "overruled" to overruled.map { (key, o) -> mapOf("key" to key, "by" to o.reporters.sorted(), "at" to o.at) },
            "sessions" to sessions.values.filter { it.expires > now }
                .map { mapOf("hash" to it.hash, "login" to it.login, "user" to it.userId, "expires" to it.expires, "seasoned" to it.seasoned, "hosting" to it.hosting, "created" to it.created) },
            "audit" to audit.map { mapOf("at" to it.at, "admin" to it.admin, "action" to it.action, "target" to it.target) },
            "likes" to likes.map { (id, users) -> mapOf("library" to id, "users" to users.sorted()) },
            "favorites" to favorites.map { (user, ids) -> mapOf("user" to user, "libraries" to ids.toList()) },
            "follows" to follows.map { (user, authors) -> mapOf("user" to user, "authors" to authors.toList()) },
            "downloads" to downloads.map { (id, total) ->
                mapOf("library" to id, "total" to total, "days" to downloadDays[id].orEmpty().toSortedMap().map { (day, n) -> listOf(day, n) })
            },
            "reviews" to reviews.values.map { reviewJson(it) },
            "deletedReviews" to deletedReviews.values.map { reviewJson(it.review) + mapOf("deletedAt" to it.at) },
            "downloaders" to downloaders.map { (id, users) -> mapOf("library" to id, "users" to users.sorted()) },
            "likeDays" to likeDays.map { (id, days) -> mapOf("library" to id, "days" to days.toSortedMap().map { (day, n) -> listOf(day, n) }) },
            "followDays" to followDays.map { (user, days) -> mapOf("user" to user, "days" to days.toSortedMap().map { (day, n) -> listOf(day, n) }) },
            "reviewsSeen" to reviewsSeen.map { (user, at) -> mapOf("user" to user, "at" to at) },
            "repliesSeen" to repliesSeen.map { (user, at) -> mapOf("user" to user, "at" to at) },
            "wishes" to wishes.values.map(::wishJson),
            "feedback" to feedback.values.map { it.json() },
            "feedbackSeen" to feedbackSeen.map { (user, at) -> mapOf("user" to user, "at" to at) },
            "inboxSeen" to inboxSeen.map { (user, at) -> mapOf("user" to user, "at" to at) },
            "wishesSeen" to wishesSeen.map { (user, at) -> mapOf("user" to user, "at" to at) },
            "poolSeen" to poolSeen.map { (user, at) -> mapOf("user" to user, "at" to at) },
            "appointments" to appointments.values.map { mapOf("user" to it.userId, "login" to it.login, "invited" to it.invited, "accepted" to it.accepted) },
            "repos" to repos.values.map { r ->
                mapOf("library" to r.library, "user" to r.userId, "repoId" to r.repoId, "repo" to r.repo, "release" to r.release,
                    "asset" to r.asset, "tag" to r.tag, "etag" to r.etag, "checked" to r.checked, "error" to r.error, "since" to r.since,
                    "failedRelease" to r.failedRelease, "failedAsset" to r.failedAsset)
            },
            "profiles" to profiles.values.map { p ->
                linkedMapOf<String, Any?>("user" to p.userId, "login" to p.login).apply {
                    if (p.support.isNotEmpty()) put("support", p.support.map { mapOf("kind" to it.kind, "label" to it.label, "value" to it.value) })
                    if (p.deleteAt > 0) put("deleteAt", p.deleteAt)
                    if (p.name.isNotEmpty()) put("name", p.name)
                    if (p.nameHidden) put("nameHidden", true)
                    if (p.bio.isNotEmpty()) put("bio", p.bio)
                    if (p.contacts.isNotEmpty()) put("contacts", p.contacts.map { mapOf("kind" to it.kind, "label" to it.label, "value" to it.value) })
                    if (p.avatar.isNotEmpty()) put("avatar", p.avatar)
                    if (p.githubAvatar.isNotEmpty()) put("githubAvatar", p.githubAvatar)
                    if (p.githubAvatarAt > 0) put("githubAvatarAt", p.githubAvatarAt)
                    if (p.customAvatar.isNotEmpty()) put("customAvatar", p.customAvatar)
                    if (p.avatarLocked) put("avatarLocked", true)
                    if (p.avatarHidden) put("avatarHidden", true)
                    if (p.removedBy.isNotEmpty()) put("removedBy", p.removedBy)
                }
            },
            "decisions" to decisions.map { d ->
                linkedMapOf<String, Any?>("id" to d.id, "kind" to d.kind, "user" to d.userId, "login" to d.login, "library" to d.library,
                    "name" to d.name, "rule" to d.rule, "note" to d.note, "at" to d.at).apply {
                    if (d.sha.isNotEmpty()) put("sha", d.sha)
                    if (d.print.isNotEmpty()) put("print", d.print)
                    if (d.review.isNotEmpty()) put("review", d.review)
                    if (d.appeal.isNotEmpty()) put("appeal", d.appeal)
                    if (d.appealedAt > 0) put("appealedAt", d.appealedAt)
                    if (d.status.isNotEmpty()) put("status", d.status)
                    if (d.answer.isNotEmpty()) put("answer", d.answer)
                    if (d.answeredAt > 0) put("answeredAt", d.answeredAt)
                    if (d.gone > 0) put("gone", d.gone)
                }
            },
        )
        val tmp = File(dir, "state.json.tmp")
        java.io.FileOutputStream(tmp).use { out ->
            out.write(Json.write(o).toByteArray())
            // (On the disk before it takes the old one's place: a power cut leaves the old state or the new, never half.)
            out.fd.sync()
        }
        // (The state before this change stays as a spare, read when state.json is missing or broken.)
        if (stateFile.isFile) bestEffort { Files.copy(stateFile.toPath(), spareFile.toPath(), StandardCopyOption.REPLACE_EXISTING) }
        Files.move(tmp.toPath(), stateFile.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        sync(dir)
    }

    private fun load(o: Map<String, Any?>) {
        for (v in o.list("libraries")) {
            val m = v.asObject() ?: continue
            val l = Library(
                id = m.str("id"), owner = m.str("owner"), ownerId = m.long("ownerId"), name = m.str("name"),
                author = m.str("author"), description = m.str("description"),
                translations = LibraryInfo.translations(m.obj("translations")), license = m.str("license"),
                homepage = m.str("homepage").ifEmpty { null }, version = m.str("version"), mono = m.int("mono"),
                color = m.int("color"), size = m.long("size"), sha256 = m.str("sha256"),
                previews = m.list("previews").filterIsInstance<String>(), previewKinds = m.list("previewKinds").filterIsInstance<String>(),
                created = m.long("created"),
                updated = m.long("updated"), hidden = m.bool("hidden"), private = m.bool("private"), expires = m.long("expires"),
                privateSince = m.long("privateSince"), privateUsed = m.long("privateUsed"),
                print = m.str("print"), wishesOff = m.bool("wishesOff"), feedbackOff = m.bool("feedbackOff"),
            )
            if (l.id.isNotEmpty()) libraries[l.id] = l
        }
        for (v in o.list("reports")) {
            val m = v.asObject() ?: continue
            reports += Report(m.str("library"), m.str("by"), m.str("reason"), m.str("note"), m.long("at"), m.long("byId"), m["counts"] != false, m.str("subject"))
        }
        for (v in o.list("audit")) {
            val m = v.asObject() ?: continue
            audit += AdminAction(m.long("at"), m.long("admin"), m.str("action"), m.str("target"))
        }
        for (v in o.list("withdrawn")) {
            val m = v.asObject() ?: continue
            if (m.str("sha").isNotEmpty()) withdrawn += Withdrawn(m.str("sha"), m.str("print"), m.long("user"), m.long("at"))
        }
        for (v in o.list("kept")) {
            val m = v.asObject() ?: continue
            if (SHA.matches(m.str("sha"))) keptCopies += KeptCopy(m.str("sha"), m.str("library"), m.str("name"), m.long("owner"), m.str("why"), m.long("at"), m.long("size"))
        }
        for (v in o.list("overruled")) {
            val m = v.asObject() ?: continue
            val by = m.list("by").filterIsInstance<String>().toSet()
            if (m.str("key").isNotEmpty() && by.isNotEmpty()) overruled[m.str("key")] = Overruled(by, m.long("at"))
        }
        for (v in o.list("incidents")) {
            val m = v.asObject() ?: continue
            if (m.long("user") != 0L) incidents += Incident(m.long("user"), m.str("kind"), m.long("at"))
        }
        for (v in o.list("sessions")) {
            val m = v.asObject() ?: continue
            val s = Session(m.str("hash"), m.str("login"), m.long("user"), m.long("expires"), m["seasoned"] == true, m["hosting"] == true, m.long("created"))
            if (s.hash.isNotEmpty()) sessions[s.hash] = s
        }
        for (v in o.list("likes")) {
            val m = v.asObject() ?: continue
            val users = m.list("users").mapNotNull { (it as? Number)?.toLong() }.toMutableSet()
            if (m.str("library").isNotEmpty() && users.isNotEmpty()) likes[m.str("library")] = users
        }
        for (v in o.list("favorites")) {
            val m = v.asObject() ?: continue
            val ids = m.list("libraries").filterIsInstance<String>().toCollection(LinkedHashSet())
            if (ids.isNotEmpty()) favorites[m.long("user")] = ids
        }
        for (v in o.list("profiles")) {
            val m = v.asObject() ?: continue
            // (A single "tip" link is what 0.6.0's first servers kept: a page named after its host.)
            val support = m.list("support").mapNotNull { e -> e.asObject()?.let { SupportEntry(it.str("kind"), it.str("label"), it.str("value")) } }
                .ifEmpty { listOfNotNull(m.str("tip").ifEmpty { null }?.let { SupportEntry("page", pageLabel(it), it) }) }
            // (Each checked as it is taken: kept as Contacts cleans it, or left out.)
            val contacts = m.list("contacts").mapNotNull { e -> e.asObject()?.let { moe.shiomi.hometint.format.Contacts.entry(it.str("kind"), it.str("label"), it.str("value")) } }
                .map { Contact(it.kind.id, it.label, it.value) }
            fun sha(key: String) = m.str(key).takeIf { SHA.matches(it) }.orEmpty()
            val p = Profile(m.long("user"), m.str("login"), support, m.long("deleteAt"), m.str("name"), m["nameHidden"] == true, m.str("bio"), contacts,
                avatar = m.str("avatar").takeIf { it == "custom" || it == "none" }.orEmpty(), githubAvatar = sha("githubAvatar"),
                githubAvatarAt = m.long("githubAvatarAt"), customAvatar = sha("customAvatar"), avatarLocked = m["avatarLocked"] == true,
                avatarHidden = m["avatarHidden"] == true, removedBy = m.str("removedBy"))
            if (p.userId != 0L) profiles[p.userId] = p
        }
        for (v in o.list("follows")) {
            val m = v.asObject() ?: continue
            val authors = m.list("authors").mapNotNull { (it as? Number)?.toLong() }.filter { it != 0L }.toCollection(LinkedHashSet())
            if (m.long("user") != 0L && authors.isNotEmpty()) follows[m.long("user")] = authors
        }
        for (v in o.list("downloads")) {
            val m = v.asObject() ?: continue
            val id = m.str("library").takeIf { it in libraries } ?: continue
            downloads[id] = m.long("total")
            val days = HashMap<Long, Int>()
            for (pair in m.list("days")) {
                val l = pair as? List<*> ?: continue
                val day = (l.getOrNull(0) as? Number)?.toLong() ?: continue
                val n = (l.getOrNull(1) as? Number)?.toInt() ?: continue
                days[day] = n
            }
            if (days.isNotEmpty()) downloadDays[id] = days
        }
        for (v in o.list("repos")) {
            val m = v.asObject() ?: continue
            val r = RepoLink(m.str("library"), m.long("user"), m.long("repoId"), m.str("repo"), m.long("release"), m.long("asset"),
                m.str("tag"), m.str("etag"), m.long("checked"), m.str("error"), m.long("since"), m.long("failedRelease"), m.long("failedAsset"))
            if (r.library in libraries && r.repoId != 0L) repos[r.library] = r
        }
        for (v in o.list("decisions")) {
            val m = v.asObject() ?: continue
            val dd = Decision(m.str("id"), m.str("kind"), m.long("user"), m.str("login"), m.str("library"), m.str("name"), m.str("rule"),
                m.str("note"), m.long("at"), m.str("appeal"), m.long("appealedAt"), m.str("status"), m.str("answer"), m.long("answeredAt"), m.long("gone"), m.str("sha"), m.str("print"), m.str("review"))
            if (dd.id.isNotEmpty() && dd.kind in Decision.KINDS) decisions += dd
        }
        for (v in o.list("reviews")) {
            val m = v.asObject() ?: continue
            val r = readReview(m)
            if (r.id.isNotEmpty() && r.library in libraries && r.userId != 0L) reviews[r.id] = r
        }
        for (v in o.list("deletedReviews")) {
            val m = v.asObject() ?: continue
            val r = readReview(m)
            if (r.id.isNotEmpty() && r.library in libraries && r.userId != 0L && r.id !in reviews) deletedReviews[r.id] = DeletedReview(r, m.long("deletedAt"))
        }
        for (v in o.list("downloaders")) {
            val m = v.asObject() ?: continue
            val id = m.str("library").takeIf { it in libraries } ?: continue
            val users = m.list("users").mapNotNull { (it as? Number)?.toLong() }.filter { it > 0 }.toHashSet()
            if (users.isNotEmpty()) downloaders[id] = users
        }
        fun days(list: List<Any?>): HashMap<Long, Int> {
            val days = HashMap<Long, Int>()
            for (pair in list) {
                val l = pair as? List<*> ?: continue
                val day = (l.getOrNull(0) as? Number)?.toLong() ?: continue
                days[day] = (l.getOrNull(1) as? Number)?.toInt() ?: continue
            }
            return days
        }
        for (v in o.list("likeDays")) {
            val m = v.asObject() ?: continue
            val id = m.str("library").takeIf { it in libraries } ?: continue
            days(m.list("days")).takeIf { it.isNotEmpty() }?.let { likeDays[id] = it }
        }
        for (v in o.list("followDays")) {
            val m = v.asObject() ?: continue
            if (m.long("user") != 0L) days(m.list("days")).takeIf { it.isNotEmpty() }?.let { followDays[m.long("user")] = it }
        }
        for (v in o.list("reviewsSeen")) {
            val m = v.asObject() ?: continue
            if (m.long("user") != 0L) reviewsSeen[m.long("user")] = m.long("at")
        }
        for (v in o.list("repliesSeen")) {
            val m = v.asObject() ?: continue
            if (m.long("user") != 0L) repliesSeen[m.long("user")] = m.long("at")
        }
        for (v in o.list("wishes")) {
            val w = readWish(v.asObject() ?: continue)
            if (w.id.isNotEmpty() && w.name.isNotEmpty() && w.library in libraries && w.userId != 0L) wishes[w.id] = w
        }
        for (v in o.list("feedback")) {
            val f = Feedback.of(v.asObject() ?: continue)
            if (f.id.isNotEmpty() && f.text.isNotEmpty() && f.library in libraries && f.userId != 0L) feedback[f.id] = f
        }
        for ((key, map) in listOf("wishesSeen" to wishesSeen, "poolSeen" to poolSeen, "feedbackSeen" to feedbackSeen, "inboxSeen" to inboxSeen)) for (v in o.list(key)) {
            val m = v.asObject() ?: continue
            if (m.long("user") != 0L) map[m.long("user")] = m.long("at")
        }
        for (v in o.list("appointments")) {
            val m = v.asObject() ?: continue
            val a = Appointment(m.long("user"), m.str("login"), m.long("invited"), m.long("accepted"))
            if (a.userId > 0) appointments[a.userId] = a
        }
    }

    companion object {
        /** How many days of downloads are kept by day (for "this week"; the totals stay). */
        private const val DOWNLOAD_DAYS = 30L

        /** How many days of likes and follows are kept by day (for the figures authors see). */
        private const val STATS_DAYS = 90L

        /** Longest report subject kept ([subject]). */
        private const val SUBJECT_MAX = 800

        /** [text] (a profile's, a review's) as a report of it keeps it ([Report.subject]). */
        fun subject(text: String): String = text.take(SUBJECT_MAX)

        /** How long a change that only counts waits to be saved ([saveSoon]). */
        private const val SOON_MS = 2_000L

        /** Sessions one user keeps at most (the newest). */
        const val SESSIONS_PER_USER = 10

        /** Writes the changes every store holds back for a moment (one thread for all; it never keeps the JVM alive). */
        private val flusher = java.util.concurrent.Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "state-flush").apply { isDaemon = true } }

        /** Temporary files of the server's own in files/ (File.createTempFile: prefix, digits, suffix). */
        private val TEMP_FILE = Regex("(upload|repo|add)\\d+\\.zip|(preview|code|avatar)\\d+\\.tmp")

        /**
         * [f]'s bytes (a file) or entries (a folder) to the disk. A folder can't be opened so on Windows: there it is left
         * to the system (best effort; the server runs on Linux).
         */
        fun sync(f: File) {
            bestEffort {
                if (f.isDirectory) java.nio.channels.FileChannel.open(f.toPath(), java.nio.file.StandardOpenOption.READ).use { it.force(true) }
                else java.nio.channels.FileChannel.open(f.toPath(), java.nio.file.StandardOpenOption.WRITE).use { it.force(true) }
            }
        }

        /** A page's name when none was given: its host ("ko-fi.com"). */
        fun pageLabel(url: String): String = runCatching { java.net.URI(url).host }.getOrNull()?.removePrefix("www.")?.take(40).orEmpty().ifEmpty { "Link" }

        fun hash(s: String): String = MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }

        private val SHA = Regex("[0-9a-f]{64}")

        /**
         * What reports of user [userId]'s picture [sha] are filed under: each picture counted apart (one shown later is
         * not hidden by reports of an earlier one); "" for all their pictures' prefix.
         */
        fun avatarKey(userId: Long, sha: String) = "avatar:$userId:$sha"

        /** How long a deleted review's copy stays ([DeletedReview]). */
        const val DELETED_KEEP_MS = 30 * 86_400_000L

        /** The review a report key is about: "review:<id>" (the review) or "reply:<id>" (the author's answer to it). */
        fun reviewOf(key: String): String? = when {
            key.startsWith("review:") -> key.removePrefix("review:")
            key.startsWith("reply:") -> key.removePrefix("reply:")
            else -> null
        }

        /** The longest note of reports of an author's answers, joined ([reportAnswer]). */
        private const val ANSWERS_MAX = 2000

        /** What reports of wish [id] are filed under. */
        fun wishKey(id: String) = "wish:$id"

        /** What reports of feedback [id] are filed under. */
        fun feedbackKey(id: String) = "feedback:$id"

        private fun stateJson(s: WishState): Map<String, Any?> = linkedMapOf<String, Any?>().apply {
            if (s.status.isNotEmpty()) put("status", s.status)
            if (s.version.isNotEmpty()) put("version", s.version)
            if (s.changed > 0) put("changed", s.changed)
            s.maybe?.let { put("maybe", mapOf("version" to it.version, "app" to it.app, "at" to it.at)) }
            if (s.reason.isNotEmpty()) put("reason", s.reason)
        }

        private fun readState(m: Map<String, Any?>): WishState = WishState(m.str("status").takeIf { it in WishState.STATUSES }.orEmpty(), m.str("version"), m.long("changed"),
            m.obj("maybe")?.let { MaybeGranted(it.str("version"), it.str("app"), it.long("at")) }, m.str("reason"))

        private fun wishJson(w: Wish): Map<String, Any?> =
            linkedMapOf<String, Any?>("id" to w.id, "library" to w.library, "user" to w.userId, "name" to w.name, "at" to w.at).apply {
                if (w.app.isNotEmpty()) put("app", w.app)
                putAll(stateJson(w.state))
                if (w.batch.isNotEmpty()) put("batch", w.batch)
                w.before?.let { put("before", stateJson(it)) }
            }

        private fun readWish(m: Map<String, Any?>): Wish = Wish(m.str("id"), m.str("library"), m.long("user"), m.str("name"), m.str("app"), m.long("at"),
            readState(m), m.str("batch"), m.obj("before")?.let(::readState))

        internal fun reviewJson(r: Review): Map<String, Any?> =
            linkedMapOf<String, Any?>("id" to r.id, "library" to r.library, "user" to r.userId, "login" to r.login, "up" to r.up,
                "text" to r.text, "at" to r.at).apply {
                if (r.anonymous) put("anonymous", true)
                if (r.edited > 0) put("edited", r.edited)
                if (r.version.isNotEmpty()) put("version", r.version)
                if (r.hidden) put("hidden", true)
                if (r.removedBy.isNotEmpty()) put("removedBy", r.removedBy)
                if (r.reply.isNotEmpty()) {
                    put("reply", r.reply)
                    put("repliedAt", r.repliedAt)
                    if (r.replyEdited > 0) put("replyEdited", r.replyEdited)
                    if (r.replyHidden) put("replyHidden", true)
                    if (r.replyRemovedBy.isNotEmpty()) put("replyRemovedBy", r.replyRemovedBy)
                }
            }

        private fun readReview(m: Map<String, Any?>): Review =
            Review(m.str("id"), m.str("library"), m.long("user"), m.str("login"), m["up"] == true, m.str("text"),
                m["anonymous"] == true, m.long("at"), m.long("edited"), m.str("version"), m["hidden"] == true, m.str("removedBy"),
                m.str("reply"), m.long("repliedAt"), m.long("replyEdited"), m["replyHidden"] == true, m.str("replyRemovedBy"))

        fun libraryJson(l: Library): Map<String, Any?> = linkedMapOf(
            "id" to l.id, "owner" to l.owner, "ownerId" to l.ownerId, "name" to l.name, "author" to l.author,
            "description" to l.description,
            "translations" to l.translations.mapValues { (_, t) -> linkedMapOf<String, Any?>().apply { t.name?.let { put("name", it) }; t.description?.let { put("description", it) } } },
            "license" to l.license, "homepage" to l.homepage, "version" to l.version, "mono" to l.mono, "color" to l.color,
            "size" to l.size, "sha256" to l.sha256, "previews" to l.previews, "previewKinds" to l.previewKinds,
            "created" to l.created, "updated" to l.updated,
            "hidden" to l.hidden, "private" to l.private, "expires" to l.expires, "privateSince" to l.privateSince,
            "privateUsed" to l.privateUsed, "print" to l.print, "wishesOff" to l.wishesOff, "feedbackOff" to l.feedbackOff,
        )
    }
}

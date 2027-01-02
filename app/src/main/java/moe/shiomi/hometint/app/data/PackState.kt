// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import android.content.Context
import java.io.File
import moe.shiomi.hometint.format.bestEffort
import org.json.JSONObject

/**
 * What a pack made here held for the apps on this phone, to tell whether one installed or updated since would get
 * another icon without making the pack again (IconPackExport.match), and whether an update of the pack changed an icon;
 * of a colour pack also what it held for apps not here ([others]). Kept in a file of its own beside the records, one for
 * each version a record names (there is a line per app).
 */
data class PackState(
    /** Each launcher entry here ("package/class", without the packs' own) and its icon ([mark]); "" without one. */
    val icons: Map<String, String>,
    /** What else the icons look like depends on (IconPackExport.lookOf). */
    val look: String,
    /** Apps updated since this time (ms) may have another icon of their own. */
    val since: Long,
    /** An app was found to have another icon than the pack: it stays so until the pack is made again. */
    val stale: Boolean = false,
    /**
     * Launcher entries of apps not here and the icons a colour pack has for them ([mark]), of the apps whose install
     * leaves the pack as it is (IconPackBuild.outsideMarks).
     */
    val others: Map<String, String> = emptyMap(),
    /**
     * Launcher entries here a colour pack has no icon for, and the apps' own icons drawn into it ([mark]; OwnIcons); ""
     * where launchers draw the app's own well.
     */
    val own: Map<String, String> = emptyMap(),
    /** The pack would have such icons, and the scale that goes with them, for another home app (Launchers.wantsOwnIcons). */
    val withoutOwn: Boolean = false,
) {
    /** Whether an app's own icon is drawn into the pack ([own]). */
    val hasOwn: Boolean get() = own.values.any { it.isNotEmpty() }

    /** Whether app entry [t]'s icon is its own (or it has none): one an update of the app may change. */
    fun mayChange(t: String): Boolean = icons[t]?.let { it.isEmpty() || it.startsWith(OWN) } ?: false

    /**
     * Whether one of the app entries [here] is new since and [covered], so that the pack would have an icon for it now
     * ([now]: its [mark]), and the pack hasn't that one already ([others]).
     */
    fun lacks(here: Collection<String>, covered: (String) -> Boolean, now: (String) -> String?): Boolean =
        here.any { t -> t !in icons && covered(t) && others[t].let { it == null || it != now(t) } }

    /** The icon the pack has for app entry [t], here or not; null without one. */
    private fun iconOf(t: String): String? = icons[t] ?: others[t]

    /** This state where the home app goes on with version [before] of the pack: of [others], those that one had too. */
    fun knownFrom(before: PackState): PackState = copy(others = others.filter { (t, icon) -> before.iconOf(t) == icon })

    /** How many of the app entries [here] the pack has no icon for: new ones only while they aren't [covered]. */
    fun missing(here: Collection<String>, covered: (String) -> Boolean): Int = here.count { t -> icons[t]?.isEmpty() ?: !covered(t) }

    companion object {
        /** Before the mark of an icon that comes from the app itself. */
        private const val OWN = "~"

        /** How [icons] names an icon with content hash [hash]: short, as there is one for each app. */
        fun mark(hash: String, own: Boolean): String = (if (own) OWN else "") + hash.take(12)

        /**
         * Whether an app here has a new or another icon in the pack made as [now] than in the one made as [before] (one
         * without a state: not known, so it counts). An app's own icon drawn into it counts when there was none: one
         * that only follows the app's update isn't worth asking for the pack to be chosen again.
         */
        fun iconsChanged(before: PackState?, now: PackState?): Boolean = before == null || now == null || before.look != now.look ||
            now.icons.any { (t, icon) -> before.iconOf(t).orEmpty() != icon } ||
            now.own.any { (t, icon) -> icon.isNotEmpty() && before.own[t].isNullOrEmpty() }

        private fun dir(ctx: Context) = File(ctx.filesDir, "icon_pack_state")

        /** [pkg] at [versionCode]: the version waiting for its install has its own beside the one installed. */
        private fun file(ctx: Context, pkg: String, versionCode: Long) = File(dir(ctx), "$pkg-$versionCode.json")

        /** Record [r]'s; null when it has none (or it can't be read). */
        fun read(ctx: Context, r: IconPackExport.Record): PackState? =
            (Durable.read(file(ctx, r.pkg, r.versionCode)) { parse(JSONObject(String(it, Charsets.UTF_8))) } as? Durable.Read.Ok)?.value

        /** Throws when it can't be saved. */
        fun write(ctx: Context, r: IconPackExport.Record, s: PackState) =
            Durable.write(file(ctx, r.pkg, r.versionCode), s.json().toString().toByteArray())

        /** Deletes the ones none of [records] names. */
        fun prune(ctx: Context, records: List<IconPackExport.Record>) = bestEffort {
            val kept = records.mapTo(HashSet()) { file(ctx, it.pkg, it.versionCode).name }
            dir(ctx).listFiles()?.forEach { if (it.name !in kept) it.delete() }
        }

        private fun parse(o: JSONObject): PackState {
            fun marks(m: JSONObject) = m.keys().asSequence().associateWith(m::getString)
            return PackState(marks(o.getJSONObject("icons")), o.getString("look"), o.getLong("since"), o.optBoolean("stale"),
                o.optJSONObject("others")?.let(::marks).orEmpty(), o.optJSONObject("own")?.let(::marks).orEmpty(), o.optBoolean("without_own"))
        }

        private fun PackState.json(): JSONObject {
            fun marks(m: Map<String, String>) = JSONObject().apply { m.forEach { (t, icon) -> put(t, icon) } }
            return JSONObject().put("look", look).put("since", since).put("stale", stale).put("icons", marks(icons))
                .apply { 
                    if (others.isNotEmpty()) put("others", marks(others))
                    if (own.isNotEmpty()) put("own", marks(own))
                    if (withoutOwn) put("without_own", true)
                }
        }
    }
}

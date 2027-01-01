// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.content.res.Resources
import androidx.core.net.toUri
import androidx.annotation.WorkerThread
import java.security.MessageDigest
import java.util.Locale
import moe.shiomi.hometint.R
import moe.shiomi.hometint.format.Contacts
import moe.shiomi.hometint.format.Safe
import moe.shiomi.hometint.format.bestEffort
import org.json.JSONObject

/**
 * An installed pack HomeTint has no record of, but can sign (the author's key was imported on another phone, or HomeTint
 * was installed again): its record is made from what the pack itself says (IconPackBuild's resources), so its author can
 * edit and update it as before.
 */
internal object PackAdoption {
    /** A language no pack has text in: the pack's own text is what it gives. */
    private val NONE = Locale.forLanguageTag("zz")

    /** Keeps a record of installed pack [pkg]; throws when it isn't one this phone can sign, or its library isn't here. */
    @WorkerThread
    fun adopt(ctx: Context, pkg: String) {
        val r = record(ctx, pkg)
        IconPackExport.adopt(ctx, r)
    }

    /**
     * Keeps a record of every pack here that has none and that this HomeTint can sign: one whose record was lost, or made
     * on another phone with the author's key. The other edition's stay its own. One that can't be read is left as it is.
     */
    @WorkerThread
    fun adoptAll(ctx: Context) {
        for (pkg in IconPackExport.unmanaged(ctx)) {
            val installed = IconPackExport.installed(ctx, pkg) ?: continue
            if (installed.ours && installed.installer != moe.shiomi.hometint.app.Edition.OTHER) bestEffort { adopt(ctx, pkg) }
        }
    }

    @Suppress("DEPRECATION") // (The flags as numbers: PackageInfoFlags is API 33.)
    private fun record(ctx: Context, pkg: String): IconPackExport.Record {
        val installed = IconPackExport.installed(ctx, pkg)
        check(installed?.ours == true && PackNames.isHomeTintPack(ctx, pkg)) { "$pkg isn't signed with a key of this phone" }
        val pm = ctx.packageManager
        val info = pm.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES)
        val signer = info.signingInfo?.apkContentsSigners?.singleOrNull()?.toByteArray() ?: error("no single signer")
        val own = ctx.createPackageContext(pkg, 0)
        val base = texts(own, pkg, NONE)
        val launcher = pm.getActivityInfo(ComponentName(pkg, "$pkg.Launcher"), PackageManager.MATCH_DISABLED_COMPONENTS)
        val made = IconPackExport.Record(
            pkg = pkg,
            name = Safe.text(base.string("ht_app_name"), LibraryRef.NAME_MAX).ifEmpty { installed.label.ifEmpty { pkg } },
            versionCode = installed.versionCode,
            style = if (base.bool("hometint_monet", true)) IconPackExport.Style.MONET else IconPackExport.Style.COLOR,
            hidden = pm.getLaunchIntentForPackage(pkg) == null,
            icons = base.int("hometint_icon_count"),
            // (Nothing to compare with: the row says its icons changed, and only the author makes it again.)
            stamp = "",
            at = info.lastUpdateTime,
            auto = false,
            page = launcher.targetActivity != IconPackExport.DIALOG_ACTIVITY,
            signer = MessageDigest.getInstance("SHA-256").digest(signer).joinToString("") { "%02x".format(it) },
            shape = base.string("hometint_vivo_shape").let { path -> PackShape.entries.firstOrNull { it.pathData == path } }
                ?: if (base.bool("hometint_vivo_open", false)) PackShape.OPEN else PackShape.SYSTEM,
            cut = base.string("hometint_cut").isNotEmpty(),
            range = IconPackExport.Range.of(base.string(RANGE)),
            tint = PackColors.of(base.string(PackColors.RESOURCE)),
            size = base.int("hometint_size").let { if (it == 0) 1f else moe.shiomi.hometint.core.Rules.clampScale(it / 100f) },
            preview = base.bool("hometint_show_preview", true),
            about = base.bool("hometint_show_about", true),
            guide = base.bool("hometint_show_guide", true),
            request = PackSupport.email(base.string("hometint_request_email").ifEmpty { null }),
            support = (0 until base.int("hometint_support_count").coerceAtMost(PackSupport.MAX_ENTRIES)).mapNotNull { support(ctx, pkg, base, it) },
            contacts = (0 until base.int("hometint_contact_count").coerceAtMost(Contacts.MAX_ENTRIES)).mapNotNull { i ->
                Contacts.entry(base.string("hometint_contact_${i}_kind"), base.string("hometint_contact_${i}_label"), base.string("hometint_contact_${i}_value"))
            },
        )
        // A pack of one library says which (PackAsset): made of that one again, and what the library says too follows it.
        library(own, base)?.let { id ->
            val lib = Store.config.libraries.firstOrNull { it.libId == id } ?: Store.config.libraries.firstOrNull { it.id == id } ?: error(ctx.getString(R.string.pack_library_removed))
            return made.copy(library = lib.id, versionName = null)
        }
        return made.copy(
            author = Safe.text(base.string("hometint_author"), LibraryRef.AUTHOR_MAX),
            description = Safe.text(base.string("hometint_description"), LibraryRef.DESCRIPTION_MAX, multiline = true),
            homepage = Safe.https(base.string("hometint_homepage")),
            translations = IconPackExport.LANGUAGES.mapNotNull { tag ->
                val t = texts(own, pkg, Locale.forLanguageTag(tag))
                // (A language the pack says nothing in gives its own text.)
                val name = t.string("ht_app_name").takeIf { it != base.string("ht_app_name") }.orEmpty()
                val description = t.string("hometint_description").takeIf { it != base.string("hometint_description") }.orEmpty()
                if (name.isEmpty() && description.isEmpty()) null else tag to IconPackExport.Text(name, description)
            }.toMap(),
            versionName = PackNames.version(info.versionName)?.takeIf { it != installed.versionCode.toString() },
        )
    }

    /** Support entry [i]; a payment code is in the pack as a picture, read as one the author picks. */
    private fun support(ctx: Context, pkg: String, t: Texts, i: Int): PackSupport.Entry? {
        val kind = PackSupport.Kind.of(t.string("hometint_support_${i}_kind")) ?: return null
        val label = t.string("hometint_support_${i}_label")
        if (kind != PackSupport.Kind.CODE) return PackSupport.clean(ctx, PackSupport.Entry(kind, label, t.string("hometint_support_${i}_value")))
        val id = t.id("ht_support_$i", "drawable").takeIf { it != 0 } ?: return null
        val picked = PackSupport.pickCode(ctx, "android.resource://$pkg/$id".toUri()) ?: return null
        return PackSupport.clean(ctx, when (picked) {
            is PackSupport.Picked.Text -> PackSupport.Entry(PackSupport.Kind.QR, label, picked.text)
            is PackSupport.Picked.Picture -> PackSupport.Entry(PackSupport.Kind.CODE, label, picked.id)
        })
    }

    /** A string of every pack: the id of the library it is made of alone, empty for HomeTint's icons as they were. */
    const val LIBRARY = "hometint_library"

    /** In a pack that leaves apps out: its range (IconPackExport.Range). */
    const val RANGE = "hometint_range"

    /** What [LIBRARY] says; null: HomeTint's icons. (A pack from before it: what its library's own file says, PackAsset.) */
    private fun library(own: Context, base: Texts): String? {
        if (base.id(LIBRARY, "string") != 0) return base.string(LIBRARY).ifEmpty { null }
        val asset = runCatching { own.assets.open(IconPacks.HOMETINT_ASSET).use { String(it.readBytes(), Charsets.UTF_8) } }.getOrNull()
        // (Without that file, as set here, one that credits a single library may be made of it: not taken for one of
        // HomeTint's icons, which its next version would then get.)
        if (asset == null) check(moe.shiomi.hometint.app.UiPrefs.fullConversion || base.int("hometint_source_count") != 1) { "what the pack is made of isn't known" }
        return asset?.let { JSONObject(it).optJSONObject("library")?.optString("id") }
    }

    /** A pack's own resources by name, in one language. */
    private class Texts(val res: Resources, val pkg: String) {
        // (By name: these are another app's resources, numbered anew in each pack.)
        @android.annotation.SuppressLint("DiscouragedApi")
        fun id(name: String, type: String): Int = res.getIdentifier(name, type, pkg)
        fun string(name: String): String = id(name, "string").let { if (it == 0) "" else res.getString(it) }
        fun int(name: String): Int = id(name, "integer").let { if (it == 0) 0 else res.getInteger(it) }.coerceAtLeast(0)
        fun bool(name: String, unset: Boolean): Boolean = id(name, "bool").let { if (it == 0) unset else res.getBoolean(it) }
    }

    // (Lint's AppBundleLocaleChanges: the locale is the pack's resources', read here; HomeTint's own never changes.)
    @android.annotation.SuppressLint("AppBundleLocaleChanges")
    private fun texts(own: Context, pkg: String, locale: Locale): Texts =
        Texts(own.createConfigurationContext(Configuration().apply { setLocale(locale) }).resources, pkg)
}

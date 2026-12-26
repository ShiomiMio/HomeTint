// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.libtools

import moe.shiomi.hometint.format.Json
import moe.shiomi.hometint.format.LibraryZip
import moe.shiomi.hometint.format.Safe
import moe.shiomi.hometint.format.SystemApps
import java.io.File

/**
 * Kinds of system app (SystemApps: Contacts, Gallery, Clock and so on, each under the packages Huawei, Honor, ColorOS,
 * OxygenOS, One UI, OriginOS, AOSP and Pixel give it) as a library covers them: for each kind it has an icon for, the
 * packages of that kind it has nothing for. HomeTint gives a library's icon to another app of the same kind only in
 * Huawei/Honor themes; on a phone an app gets an icon by its own package, so a library meant for many phones has a
 * folder (or an alias) for each.
 */
object SystemAppKinds {
    /**
     * Packages two kinds share: Android's Contacts package is the Phone app too on many phones (ColorOS, MIUI, Huawei's
     * and Honor's), so an icon given to the package would be Phone's as well.
     */
    private val SHARED = setOf("com.android.contacts")

    /**
     * Products with a logo of their own, which a phone maker's app of the same kind doesn't share and which are often on
     * one phone with it (Chrome and Samsung Internet, Google Play and Galaxy Store): they neither give another package
     * their icon nor take one.
     */
    private val PRODUCTS = setOf("com.android.chrome", "com.google.android.gm", "com.google.android.keep", "com.google.android.apps.photos",
        "com.google.android.apps.youtube.music", "com.google.android.apps.fitness", "com.fitbit.FitbitMobile")

    /** Kinds that are nothing but such products: each brand's app store, shop, community and wallet. */
    private val PRODUCT_KINDS = setOf("store", "mall", "club", "wallet")

    /** [role]'s packages: Huawei's and Honor's names for it, then the other phones' apps (no entry points). */
    fun packages(role: SystemApps.Role): List<String> =
        (role.theme + role.apps).filter { Safe.target(it) == it && '/' !in it && !it.substringAfterLast('.').endsWith("Activity") }.distinct()

    /**
     * A kind the library covers: the package whose icons the others can take ([from]: the most complete, the first in
     * [packages] order of those), the packages the library has nothing for. [source]: the package whose images they are
     * ([from], or the app it is an alias of); [flat]: its Monet icon when that isn't in its folder ("com.example.png").
     */
    class Gap(val role: SystemApps.Role, val from: String, val missing: List<String>, internal val source: String, internal val flat: String?)

    fun gaps(lib: Library): List<Gap> {
        val folders = HashSet<String>()
        val mono = HashMap<String, String>()
        val color = HashSet<String>()
        for (img in lib.images) {
            if (img.kind == LibraryZip.Kind.COVER) continue
            val top = img.path.substringBefore('/', "")
            if (top.isNotEmpty() && Safe.target(top) == top) folders += top
            val app = LibraryZip.appOf(img.item) ?: continue
            if (img.kind == LibraryZip.Kind.COLOR) color += app else mono.putIfAbsent(app, img.path)
        }
        val aliases = lib.info.aliases
        val aliased = aliases.keys.mapTo(HashSet()) { it.substringBefore('/') }
        // (As readers take them: an app with an icon of its own keeps it, whatever its alias says.)
        fun source(pkg: String) = if (pkg in mono || pkg in color) pkg else aliases[pkg] ?: pkg
        fun icons(pkg: String) = source(pkg).let { (if (it in color) 2 else 0) + (if (it in mono) 1 else 0) }
        val out = ArrayList<Gap>()
        for (role in SystemApps.ROLES) {
            if (role.key in PRODUCT_KINDS) continue
            val pkgs = packages(role).filter { it !in PRODUCTS }
            // (Only an entry point's icon, say, is nothing another package could take.)
            val from = pkgs.maxByOrNull(::icons)?.takeIf { icons(it) > 0 && '/' !in source(it) } ?: continue
            val missing = pkgs.filter { it !in folders && it !in mono && it !in aliased && it !in SHARED }
            val source = source(from)
            if (missing.isNotEmpty()) out += Gap(role, from, missing, source, mono[source]?.takeIf { it.substringBeforeLast('/', "") != source })
        }
        return out
    }

    /**
     * Each gap of folder library [dir] filled with copies of its kind's folder (the files at its top: icons, layers,
     * clocks, calendars, dynamic pictures; not those for one entry point, "<activity>_…", which name an activity of that
     * package), which `pack` turns into aliases. A clock's data (the pack data file names it by app) is given to the
     * copies too; where that file has no room left, a copy goes without the clock. A package folder that exists is left
     * alone. Returns the folders made.
     */
    fun copy(dir: File, base: String, gaps: List<Gap>): List<String> {
        val top = if (base.isEmpty()) dir else File(dir, base.removeSuffix("/"))
        val made = ArrayList<String>()
        val dataFile = File(top, LibraryZip.PACK_DATA)
        val data = dataFile.takeIf { it.isFile && it.length() <= LibraryZip.MAX_PACK_DATA_BYTES }?.let { LibraryZip.packData(it.readBytes()) } ?: LibraryZip.PackData()
        val clocks = LinkedHashMap(data.clocks)
        for (g in gaps) {
            val files = File(top, g.source).listFiles().orEmpty().filter { it.isFile && !forEntryPoint(it.name) }.sortedBy { it.name }
                .associateByTo(LinkedHashMap()) { it.name }
            g.flat?.let { File(top, it) }?.takeIf { it.isFile }?.let { files.putIfAbsent("monochrome." + it.extension.lowercase(), it) }
            if (files.isEmpty()) continue
            for (pkg in g.missing) {
                val dest = File(top, pkg)
                if (dest.exists()) continue
                dest.mkdirs()
                val clock = clocks[g.source]
                val room = pkg in clocks || clocks.size < LibraryZip.MAX_CLOCKS
                for ((name, f) in files) if (room || clock == null || LibraryZip.clockOf("$pkg/$name") == null) f.copyTo(File(dest, name))
                if (room && clock != null) clocks.putIfAbsent(pkg, clock)
                made += pkg
            }
        }
        if (clocks.size > data.clocks.size)
            dataFile.writeText(Unpack.pretty(Json.parse(LibraryZip.packDataJson(data.copy(clocks = clocks)).toByteArray())) + "\n")
        return made
    }

    /** A file for one entry point of its package: its name starts with the activity's full class name (dots in it). */
    private fun forEntryPoint(name: String): Boolean = '.' in name.removePrefix(".").substringBeforeLast('.') || name.startsWith("dialer_")
}

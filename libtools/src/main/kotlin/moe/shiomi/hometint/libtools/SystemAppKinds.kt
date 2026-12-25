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

    /** [role]'s packages: Huawei's and Honor's names for it, then the other phones' apps (no entry points). */
    fun packages(role: SystemApps.Role): List<String> =
        (role.theme + role.apps).filter { Safe.target(it) == it && '/' !in it && !it.substringAfterLast('.').endsWith("Activity") }.distinct()

    /** A kind the library covers: the package whose folder it has ([from], the first in [packages] order), the packages without one. */
    class Gap(val role: SystemApps.Role, val from: String, val missing: List<String>)

    /** The apps [lib] has a folder of images for, and those its aliases give one. */
    private fun apps(lib: Library): Pair<Set<String>, Set<String>> {
        val own = HashSet<String>()
        for (img in lib.images) {
            if (img.kind == LibraryZip.Kind.COVER) continue
            val top = img.path.substringBefore('/', "")
            if (top.isNotEmpty() && Safe.target(top) == top) own += top
        }
        return own to lib.info.aliases.keys.map { it.substringBefore('/') }.toSet()
    }

    fun gaps(lib: Library): List<Gap> {
        val (own, aliased) = apps(lib)
        val out = ArrayList<Gap>()
        for (role in SystemApps.ROLES) {
            val pkgs = packages(role)
            val from = pkgs.firstOrNull { it in own } ?: continue
            val missing = pkgs.filter { it !in own && it !in aliased && it !in SHARED }
            if (missing.isNotEmpty()) out += Gap(role, from, missing)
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
            val src = File(top, g.from)
            val files = src.listFiles()?.filter { it.isFile && !forEntryPoint(it.name) }?.sortedBy { it.name } ?: continue
            if (files.isEmpty()) continue
            for (pkg in g.missing) {
                val dest = File(top, pkg)
                if (dest.exists()) continue
                dest.mkdirs()
                val clock = clocks[g.from]
                val room = pkg in clocks || clocks.size < LibraryZip.MAX_CLOCKS
                for (f in files) if (room || clock == null || LibraryZip.clockOf("$pkg/${f.name}") == null) f.copyTo(File(dest, f.name))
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

// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.annotation.WorkerThread
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import moe.shiomi.hometint.app.data.IconPackExport.MIN_SDK
import moe.shiomi.hometint.app.data.IconPackExport.Record

/**
 * A pack as an Android project (Android Studio, Gradle), for stores that take app bundles only (Google Play) and for
 * authors who build it themselves: the icon pack template's sources (Apache-2.0; assets/iconpack/project.zip, made
 * from iconpack/ when HomeTint is built) and the pack's own files as source, from the same build that makes its APK
 * (IconPackBuild): icons, icon maps, texts in its languages, its manifest.
 *
 * Nothing in it comes from the pack's texts but its resources (escaped: they stay text); the build scripts take only
 * the package name and version, both checked.
 */
internal object IconPackProject {
    const val ASSET = "iconpack/project.zip"

    /** Files of the template project whose names end in this are filled in for the pack (and lose it). */
    private const val FILLED = ".in"

    /** The pack whose project is being exported (one at a time, on a thread of its own: pages may come and go). */
    val running = mutableStateOf<String?>(null)

    /** How many icons the export has looked at so far, and how many there are (0: not known yet). */
    val progress = mutableIntStateOf(0)
    val total = mutableIntStateOf(0)

    /** The last export's outcome, until a page has said it. */
    val finished = mutableStateOf<Boolean?>(null)

    /**
     * Exports pack [r]'s project into document [uri] (picked in the system's file picker), which is written only once the
     * project is made: a document just made goes again when it can't be, or when another export is still running; an
     * existing file chosen to be written over stays.
     */
    fun start(ctx: Context, r: Record, uri: Uri) {
        val app = ctx.applicationContext
        synchronized(this) {
            if (running.value != null) {
                Thread({ Convert.deleteIfEmpty(app, uri) }, "HomeTintProject").start()
                return
            }
            running.value = r.pkg
        }
        progress.intValue = 0
        total.intValue = 0
        Thread({
            val ok = runCatching {
                WorkJob.during(app) {
                    export(app, r, uri) { n, all ->
                        progress.intValue = n
                        total.intValue = all
                    }
                }
            }.onFailure {
                Log.w(IconPackExport.TAG, "project export failed", it)
                // (Written to in part, it is gone already: Exports.document.)
                Convert.deleteIfEmpty(app, uri)
            }.isSuccess
            finished.value = ok
            running.value = null
        }, "HomeTintProject").start()
    }

    /** The project of pack [r] as a zip (a folder named after its package) into document [uri]. */
    @WorkerThread
    private fun export(ctx: Context, r: Record, uri: Uri, progress: (Int, Int) -> Unit) {
        require(PackNames.valid(r.pkg)) { "package name: ${r.pkg}" }
        val spool = java.io.File.createTempFile("project", null, ctx.cacheDir)
        SpooledFiles(spool).use {
            val project = IconPackBuild.Project(it)
            val fields = fields(build(ctx, r, progress, project), ctx.applicationInfo.targetSdkVersion)
            Exports.document(ctx, uri, spool.length()) { out ->
                ctx.assets.open(ASSET).use { template -> write(template, project.files, fields, r.pkg + "/", out) }
            }
        }
    }

    /** Fills [project] with pack [r]'s files; returns the record as the pack says it (IconPackBuild.build). */
    private fun build(ctx: Context, r: Record, progress: (Int, Int) -> Unit, project: IconPackBuild.Project): Record {
        val (apk, made) = IconPackBuild.build(ctx, r, forHere = false, progress, project)
        try {
            // Checked as every pack is: the project holds what this APK holds.
            PackGuard.check(ctx, apk, r.pkg)
        } finally {
            apk.parentFile?.deleteRecursively()
        }
        return made
    }

    /** What the template project's [FILLED] files are filled in with. */
    internal fun fields(r: Record, targetSdk: Int): Map<String, String> {
        val versionName = r.versionName?.let(PackNames::version) ?: r.versionCode.toString()
        // (Both are checked names, without quotes, backslashes or dollar signs: nothing to escape in a Kotlin string.)
        check(PackNames.valid(r.pkg) && PackNames.version(versionName) == versionName)
        // The resource qualifiers of the languages the pack has its own name or description in (kept by the build).
        val locales = r.translations.keys.filter { it in IconPackExport.LANGUAGES }.map { IconPackExport.configOf(it).qualifiers }
            .filter { it.isNotEmpty() }.distinct().sorted()
        check(locales.all { Regex("[a-z]{2,3}(-r[A-Z]{2})?").matches(it) })
        return mapOf(
            "@PACKAGE@" to r.pkg,
            "@VERSION_CODE@" to r.versionCode.toString(),
            "@VERSION_NAME@" to versionName,
            "@MIN_SDK@" to MIN_SDK.toString(),
            "@TARGET_SDK@" to targetSdk.toString(),
            "@PACK_LOCALES@" to locales.joinToString(", ") { "\"$it\"" },
        )
    }

    /** The template project from [template] (with its [FILLED] files filled in) and the pack's [files], under [root]. */
    internal fun write(template: InputStream, files: Map<String, ByteArray>, fields: Map<String, String>, root: String, out: OutputStream) {
        val written = HashSet<String>()
        ZipOutputStream(out).use { zip ->
            fun put(name: String, bytes: ByteArray) {
                require(!name.startsWith("/") && !name.contains("..") && !name.contains('\\')) { "path: $name" }
                check(written.add(name)) { "$name twice" }
                zip.putNextEntry(ZipEntry(root + name))
                zip.write(bytes)
                zip.closeEntry()
            }
            ZipInputStream(template).use { src ->
                while (true) {
                    val e = src.nextEntry ?: break
                    if (e.isDirectory) continue
                    val bytes = src.readBytes()
                    if (e.name.endsWith(FILLED)) {
                        var text = String(bytes, Charsets.UTF_8)
                        for ((k, v) in fields) text = text.replace(k, v)
                        check(!Regex("@[A-Z_]+@").containsMatchIn(text)) { "${e.name}: not filled in" }
                        put(e.name.removeSuffix(FILLED), text.toByteArray())
                    } else {
                        put(e.name, bytes)
                    }
                }
            }
            for ((name, bytes) in files) put(name, bytes)
        }
    }
}

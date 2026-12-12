// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.apk

/** An attribute in the android namespace: the platform finds it by [id], tools and lite parsers by [name]. */
class Attr(val name: String, val id: Int) {
    override fun toString() = "android:$name(0x%08x)".format(id)
}

/**
 * Framework attribute ids (android.R.attr; they never change once public). Each property is named exactly like the
 * attribute, which the unit test checks against android.jar.
 */
object AndroidAttrs {
    const val NS = "http://schemas.android.com/apk/res/android"

    // Manifest.
    val theme = Attr("theme", 0x01010000)
    val label = Attr("label", 0x01010001)
    val icon = Attr("icon", 0x01010002)
    val name = Attr("name", 0x01010003)
    val permission = Attr("permission", 0x01010006)
    val hasCode = Attr("hasCode", 0x0101000c)
    val enabled = Attr("enabled", 0x0101000e)
    val exported = Attr("exported", 0x01010010)
    val process = Attr("process", 0x01010011)
    val taskAffinity = Attr("taskAffinity", 0x01010012)
    private val stateNotNeeded = Attr("stateNotNeeded", 0x01010016)
    val excludeFromRecents = Attr("excludeFromRecents", 0x01010017)
    val priority = Attr("priority", 0x0101001c)
    private val launchMode = Attr("launchMode", 0x0101001d)
    val description = Attr("description", 0x01010020)
    val value = Attr("value", 0x01010024)
    val resource = Attr("resource", 0x01010025)
    val targetActivity = Attr("targetActivity", 0x01010202)
    val minSdkVersion = Attr("minSdkVersion", 0x0101020c)
    val versionCode = Attr("versionCode", 0x0101021b)
    val versionName = Attr("versionName", 0x0101021c)
    val noHistory = Attr("noHistory", 0x0101022d)
    val targetSdkVersion = Attr("targetSdkVersion", 0x01010270)
    private val maxSdkVersion = Attr("maxSdkVersion", 0x01010271)
    val allowBackup = Attr("allowBackup", 0x01010280)
    val supportsRtl = Attr("supportsRtl", 0x010103af)
    val roundIcon = Attr("roundIcon", 0x0101052c)
    val versionCodeMajor = Attr("versionCodeMajor", 0x01010576)

    // Hidden in android.jar's R.attr but public in the framework's resource table (aapt2 writes them).
    val compileSdkVersion = Attr("compileSdkVersion", 0x01010572)
    val compileSdkVersionCodename = Attr("compileSdkVersionCodename", 0x01010573)

    // Drawables: <adaptive-icon> children, <bitmap>, <inset>, <color>/<shape>, <layer-list> items.
    val id = Attr("id", 0x010100d0)
    val gravity = Attr("gravity", 0x010100af)
    val src = Attr("src", 0x01010119)
    private val antialias = Attr("antialias", 0x0101011a)
    val filter = Attr("filter", 0x0101011b)
    private val dither = Attr("dither", 0x0101011c)
    val tint = Attr("tint", 0x01010121)
    val height = Attr("height", 0x01010155)
    val width = Attr("width", 0x01010159)
    val drawable = Attr("drawable", 0x01010199)
    val color = Attr("color", 0x010101a5)
    private val insetLeft = Attr("insetLeft", 0x010101b7)
    private val insetRight = Attr("insetRight", 0x010101b8)
    private val insetTop = Attr("insetTop", 0x010101b9)
    private val insetBottom = Attr("insetBottom", 0x010101ba)
    private val tileMode = Attr("tileMode", 0x01010201)
    val alpha = Attr("alpha", 0x0101031f)
    private val mipMap = Attr("mipMap", 0x010103cd)
    val autoMirrored = Attr("autoMirrored", 0x010103ea)
    private val tintMode = Attr("tintMode", 0x010103fb)
    val inset = Attr("inset", 0x010104b5)
    // <rotate> (a clock's hands).
    val fromDegrees = Attr("fromDegrees", 0x010101b3)
    val toDegrees = Attr("toDegrees", 0x010101b4)
    // <layer-list> ("stack": each layer laid out in the whole bounds, not inside the layers' padding before it).
    val paddingMode = Attr("paddingMode", 0x01010457)

    /** Every attribute above. */
    val all: List<Attr> = listOf(
        theme, label, icon, name, permission, hasCode, enabled, exported, process, taskAffinity, stateNotNeeded,
        excludeFromRecents, priority, launchMode, description, value, resource, targetActivity, minSdkVersion,
        versionCode, versionName, noHistory, targetSdkVersion, maxSdkVersion, allowBackup, supportsRtl, roundIcon,
        versionCodeMajor,
        compileSdkVersion, compileSdkVersionCodename,
        id, gravity, src, antialias, filter, dither, tint, height, width, drawable, color,
        insetLeft, insetRight, insetTop, insetBottom, tileMode, alpha, mipMap, autoMirrored, tintMode, inset,
        fromDegrees, toDegrees, paddingMode,
    )

    private val byName = all.associateBy { it.name }

    /** The attribute called [name], or null when it is not in this table. */
    fun byName(name: String): Attr? = byName[name]
}

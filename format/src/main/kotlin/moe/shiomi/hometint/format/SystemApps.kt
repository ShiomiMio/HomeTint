// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.format

/**
 * The system apps each brand ships under its own package (Contacts, Camera, Clock…), so that a theme gets an icon
 * for the Huawei and Honor apps of a kind from an icon made on another phone, and a theme read on another phone gives
 * its icons to the apps of the same kind there. Huawei's and Honor's names are the ones their themes use (Huawei's
 * own themes give the EMUI and HarmonyOS names the same picture, as HarmonyOS 4's preset themes have them; Honor's are
 * those of Honor's own MagicOS themes and launcher, and the Huawei ones Honor's theme app renames); other brands' are
 * their apps' packages.
 */
object SystemApps {
    /**
     * A kind of system app: [theme], the names Huawei's and Honor's themes give its icon (without ".png"; a package,
     * or for Phone the class of the entry point it shares the Contacts package with); [apps], the packages it has on
     * other phones, those named in [theme] included: a phone maker's own first, then AOSP's, then Google's (an app a
     * phone came with before one from Google Play).
     */
    class Role(val key: String, val theme: List<String>, apps: List<String>) {
        val apps: List<String> = (apps + theme.filter { Safe.target(it) == it && !it.endsWith("Activity") }).distinct()
            .sortedBy { if (it.startsWith("com.google.")) 2 else if (it.startsWith("com.android.")) 1 else 0 }
    }

    /** Huawei's and Honor's Phone: the entry point of the Contacts package of that class. */
    const val DIALER_CLASS = "com.android.contacts.activities.DialtactsActivity"

    val ROLES: List<Role> = listOf(
        Role("contacts", listOf("com.android.contacts", "com.huawei.contacts", "com.hihonor.contacts"),
            listOf("com.google.android.contacts", "com.samsung.android.app.contacts")),
        Role("dialer", listOf(DIALER_CLASS),
            listOf("com.google.android.dialer", "com.android.dialer", "com.samsung.android.dialer")),
        Role("messages", listOf("com.android.mms", "com.hihonor.mms"),
            listOf("com.google.android.apps.messaging", "com.android.messaging", "com.samsung.android.messaging")),
        Role("camera", listOf("com.huawei.camera", "com.hihonor.camera"),
            listOf("com.android.camera", "com.android.camera2", "com.google.android.GoogleCamera", "com.oplus.camera",
                "com.oneplus.camera", "com.sec.android.app.camera")),
        Role("gallery", listOf("com.android.gallery3d", "com.huawei.photos", "com.hihonor.photos"),
            listOf("com.coloros.gallery3d", "com.oneplus.gallery", "com.miui.gallery", "com.sec.android.gallery3d")),
        Role("calendar", listOf("com.android.calendar", "com.huawei.calendar", "com.hihonor.calendar"),
            listOf("com.google.android.calendar", "com.coloros.calendar", "com.samsung.android.calendar")),
        Role("clock", listOf("com.android.deskclock", "com.huawei.deskclock", "com.hihonor.deskclock"),
            listOf("com.google.android.deskclock", "com.coloros.alarmclock", "com.oneplus.deskclock", "com.sec.android.app.clockpackage")),
        Role("calculator", listOf("com.android.calculator2", "com.huawei.calculator", "com.hihonor.calculator"),
            listOf("com.google.android.calculator", "com.coloros.calculator", "com.oneplus.calculator", "com.miui.calculator",
                "com.sec.android.app.popupcalculator")),
        Role("email", listOf("com.android.email", "com.huawei.email", "com.hihonor.email"),
            listOf("com.samsung.android.email.provider")),
        Role("notes", listOf("com.example.android.notepad", "com.huawei.notepad", "com.hihonor.notepad"),
            listOf("com.miui.notes", "com.samsung.android.app.notes")),
        Role("recorder", listOf("com.android.soundrecorder", "com.huawei.soundrecorder", "com.hihonor.soundrecorder"),
            listOf("com.coloros.soundrecorder", "com.google.android.apps.recorder", "com.sec.android.app.voicenote")),
        Role("files", listOf("com.huawei.hidisk", "com.huawei.filemanager", "com.hihonor.filemanager"),
            listOf("com.google.android.apps.nbu.files", "com.coloros.filemanager", "com.android.fileexplorer", "com.sec.android.app.myfiles")),
        Role("documents", listOf("com.android.documentsui"), listOf("com.google.android.documentsui")),
        Role("browser", listOf("com.android.browser", "com.huawei.browser", "com.hihonor.android.browser", "com.honor.browser",
            "com.hihonor.baidu.browser"), listOf("com.heytap.browser", "com.sec.android.app.sbrowser")),
        Role("music", listOf("com.android.mediacenter", "com.huawei.music", "com.hihonor.cloudmusic"),
            listOf("com.heytap.music", "com.miui.player")),
        Role("video", listOf("com.huawei.himovie", "com.huawei.himovie.overseas", "com.hihonor.video"), emptyList()),
        Role("radio", listOf("com.huawei.android.FMRadio", "com.hihonor.android.fmradio"), emptyList()),
        Role("health", listOf("com.huawei.health", "com.hihonor.health"),
            listOf("com.sec.android.app.shealth", "com.google.android.apps.fitness")),
        Role("wallet", listOf("com.huawei.wallet", "com.hihonor.wallet"),
            listOf("com.samsung.android.spay", "com.google.android.apps.walletnfcrel")),
        Role("finder", listOf("com.huawei.android.findmyphone", "com.hihonor.findmydevice", "com.hihonor.devicefinder"), listOf("com.google.android.apps.adm")),
        Role("measure", listOf("com.huawei.ar.measure", "com.hihonor.ar.measure"), emptyList()),
        Role("thermometer", listOf("com.huawei.thermometer", "com.hihonor.thermometer"), emptyList()),
        Role("remote", listOf("com.huawei.android.remotecontroller", "com.hihonor.android.remotecontroller"), emptyList()),
        Role("pen", listOf("com.huawei.stylus.mpenzone", "com.hihonor.stylus.mpenzone"), emptyList()),
        Role("mall", listOf("com.vmall.client", "com.hihonor.vmall"), emptyList()),
        Role("weather", listOf("com.huawei.android.totemweather", "com.huawei.android.totemweatherapp", "com.hihonor.android.totemweather",
            "com.hihonor.android.totemweatherapp"),
            listOf("com.coloros.weather2", "com.miui.weather2")),
        Role("mirror", listOf("com.android.hwmirror", "com.huawei.mirror", "com.hihonor.mirror"), emptyList()),
        Role("compass", listOf("com.huawei.compass", "com.hihonor.compass"), emptyList()),
        Role("themes", listOf("com.huawei.android.thememanager", "com.hihonor.android.thememanager"), emptyList()),
        Role("store", listOf("com.huawei.appmarket", "com.hihonor.appmarket"), emptyList()),
        Role("clone", listOf("com.hicloud.android.clone", "com.hihonor.android.clone"), emptyList()),
        Role("manager", listOf("com.huawei.systemmanager", "com.hihonor.systemmanager"), emptyList()),
        Role("tips", listOf("com.huawei.android.tips", "com.hihonor.tips"), emptyList()),
        Role("service", listOf("com.huawei.phoneservice", "com.hihonor.phoneservice"), emptyList()),
        Role("games", listOf("com.huawei.gamebox", "com.huawei.gamecenter", "com.hihonor.gamecenter"), emptyList()),
        Role("reader", listOf("com.huawei.hwireader", "com.huawei.hwread.al", "com.huawei.hwread.dz", "com.huawei.hwread.dznew",
            "com.hihonor.dz.reader"), emptyList()),
        Role("club", listOf("com.huawei.fans", "com.honor.club"), emptyList()),
        Role("roaming", listOf("com.huawei.hiskytone", "com.hihonor.redteamobile.roaming"), emptyList()),
    )

    private val byApp: Map<String, Role> = HashMap<String, Role>().apply { for (r in ROLES) for (a in r.apps) putIfAbsent(a, r) }
    private val byThemeName: Map<String, Role> = HashMap<String, Role>().apply { for (r in ROLES) for (n in r.theme) putIfAbsent(n, r) }
    private val dialer = ROLES.first { it.key == "dialer" }
    private val contacts = ROLES.first { it.key == "contacts" }

    /**
     * The kind of app target [target] ("<package>" or "<package>/<activity class>") is: by its package, except that an
     * entry point of a Contacts package whose class names a dialer ("Dialtacts", "Dialer") is Phone, as on Huawei,
     * Honor, ColorOS and MIUI, where Phone is an entry point of Contacts. Null for any other app.
     */
    fun roleOf(target: String): Role? {
        val pkg = target.substringBefore('/')
        val act = target.substringAfter('/', "")
        val r = byApp[pkg] ?: return null
        if (r === contacts && act.isNotEmpty()) {
            val cls = act.substringAfterLast('.')
            if (cls.contains("Dialtacts", true) || cls.contains("Dialer", true)) return dialer
        }
        return r
    }

    /** The kind of app a theme's icon name (without ".png") is one of Huawei's or Honor's names for; null for any other. */
    fun roleOfThemeName(name: String): Role? = byThemeName[name]
}

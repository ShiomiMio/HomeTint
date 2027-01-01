// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2027 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.format

/**
 * Apps that come only with the system of a phone maker, and so can't be on another maker's phone: an icon pack for one
 * phone can do without them (IconPackExport.Range.USABLE). Told by package: what a maker's packages begin with, but for
 * its apps that other phones have too ([ELSEWHERE]: health, smart home, moving to a new phone, shops…), and Android's own
 * apps. Google's apps and every app of others are not among them. Nothing is lost by one that is missing from
 * [ELSEWHERE]: once it is on the phone, the pack has its icon as that of any app there.
 */
object OtherMakers {
    /** A phone maker: words in its phones' maker or brand names ([names]), and how its apps' packages begin. */
    enum class Maker(val names: List<String>, internal val prefixes: List<String>) {
        HUAWEI(listOf("huawei"), listOf("com.huawei.", "com.hicloud.", "com.vmall.", "com.android.huawei.", "com.android.hwmirror", "com.example.android.notepad")),
        HONOR(listOf("honor"), listOf("com.hihonor.", "com.honor.", "cn.honor.")),
        XIAOMI(listOf("xiaomi", "redmi", "poco"), listOf("com.miui.", "com.xiaomi.", "com.mi.", "com.mipay.", "com.duokan.")),
        OPPO(listOf("oppo", "oneplus", "realme"), listOf("com.coloros.", "com.oplus.", "com.heytap.", "com.oppo.", "com.oneplus.",
            "net.oneplus.", "com.realme.", "com.nearme.", "com.finshell.", "andes.oplus.", "com.oppoex.", "com.redteamobile.roaming")),
        VIVO(listOf("vivo", "iqoo"), listOf("com.vivo.", "com.bbk.", "com.iqoo.", "com.android.bbk", "com.android.BBK", "com.android.VideoPlayer", "com.android.vivo.")),
        SAMSUNG(listOf("samsung"), listOf("com.samsung.", "com.sec.", "com.android.samsung.")),
        ;

        companion object {
            /** The makers named in [names] (a phone's maker and brand: an older Honor phone is Huawei's too). */
            fun of(vararg names: String): Set<Maker> = entries.filterTo(LinkedHashSet()) { m -> m.names.any { n -> names.any { it.contains(n, ignoreCase = true) } } }
        }
    }

    /** Whether [pkg] comes only with systems that aren't this phone's, whose makers are [own]. */
    fun only(pkg: String, own: Set<Maker>): Boolean {
        if (elsewhere(pkg)) return false
        val maker = Maker.entries.firstOrNull { m -> m.prefixes.any(pkg::startsWith) }
        return if (maker != null) maker !in own else pkg in BUILT_IN
    }

    /** Whether [pkg] is a maker's app that people install on other makers' phones too. */
    fun elsewhere(pkg: String): Boolean = pkg in ELSEWHERE || ELSEWHERE_FAMILIES.any(pkg::startsWith)

    /**
     * Android's own apps, which only come with a system (by name: apps of others have "com.android." names too). The
     * phone's own are on it, so the others are those of other systems.
     */
    private val BUILT_IN = setOf(
        "com.android.bluetooth", "com.android.browser", "com.android.calculator2", "com.android.calendar",
        "com.android.camera", "com.android.camera2", "com.android.contacts", "com.android.deskclock",
        "com.android.dialer", "com.android.documentsui", "com.android.egg", "com.android.email",
        "com.android.fileexplorer", "com.android.filemanager", "com.android.fmradio", "com.android.gallery3d",
        "com.android.incallui", "com.android.launcher", "com.android.launcher3", "com.android.mediacenter",
        "com.android.messaging", "com.android.mms", "com.android.music", "com.android.notes",
        "com.android.permissioncontroller", "com.android.phone", "com.android.printspooler", "com.android.privatespace",
        "com.android.providers.downloads.ui", "com.android.quicksearchbox", "com.android.settings",
        "com.android.soundrecorder", "com.android.stk", "com.android.systemui", "com.android.thememanager",
        "com.android.traceur", "com.android.updater", "com.android.virtualization.terminal", "com.android.voicedialer",
        "com.android.wifi.dialog",
    )

    /** Makers' apps that people install on other makers' phones: from app stores or the maker's site. */
    private val ELSEWHERE = setOf(
        "cn.honor.qinxuan", "com.bbk.smart", "com.coloros.backuprestore", "com.coloros.videoeditor",
        "com.duokan.fiction", "com.duokan.free", "com.duokan.freereader", "com.duokan.phone.remotecontroller",
        "com.duokan.reader", "com.finshell.finance", "com.heytap.headset", "com.heytap.health",
        "com.heytap.health.international", "com.heytap.mall", "com.heytap.smarthome", "com.hicloud.android.clone",
        "com.hicloud.browser", "com.hihonor.android.clone", "com.hihonor.appmarket", "com.hihonor.health",
        "com.hihonor.heartstudy", "com.hihonor.hstore.global", "com.hihonor.id", "com.hihonor.magichome",
        "com.hihonor.parentcontrol.parent", "com.hihonor.phoneservice", "com.hihonor.remotedesktop",
        "com.hihonor.vmall", "com.honor.club", "com.honor.global", "com.huawei.CloudLink", "com.huawei.allianceapp",
        "com.huawei.appmarket", "com.huawei.ardoctor", "com.huawei.audiogenesis", "com.huawei.bone", "com.huawei.cloud",
        "com.huawei.deveco.assistant", "com.huawei.educenter", "com.huawei.eplus", "com.huawei.eplussmb",
        "com.huawei.eplussoho", "com.huawei.espacev2", "com.huawei.fans", "com.huawei.fusionhome", "com.huawei.gamebox",
        "com.huawei.genexcloud.speedtest", "com.huawei.health", "com.huawei.hwid", "com.huawei.hwireader",
        "com.huawei.hwread.dz", "com.huawei.hwsearch", "com.huawei.ideashare", "com.huawei.maps.app",
        "com.huawei.marketplace.cloudstore", "com.huawei.music", "com.huawei.mw", "com.huawei.ohos.inputmethod",
        "com.huawei.petalmail", "com.huawei.research", "com.huawei.smarthome", "com.huawei.smartpvms",
        "com.huawei.smartspeaker", "com.huawei.study.hiresearch", "com.huawei.support.mobile",
        "com.huawei.support.mobile.enterprise", "com.huawei.welink", "com.huawei.welinknow", "com.huawei.works",
        "com.iqoo.space", "com.iqoo.website.gp", "com.mi.android.globalFileexplorer", "com.mi.android.globallauncher",
        "com.mi.android.go.globallauncher", "com.mi.car.mobile", "com.mi.earphone", "com.mi.global.bbs",
        "com.mi.global.pocobbs", "com.mi.global.shop", "com.mi.globalbrowser", "com.mi.globalbrowser.mini",
        "com.mi.health", "com.mi.liveassistant", "com.mi.print", "com.mi.vtalk", "com.miui.calculator",
        "com.miui.enbbs", "com.miui.huanji", "com.miui.miuibbs", "com.oneplus.backuprestore", "com.oneplus.bbs",
        "com.oneplus.brickmode", "com.oneplus.health.international", "com.oneplus.mall", "com.oneplus.store",
        "com.oppo.community", "com.oppo.community.global", "com.oppo.store", "com.oppo.store.saas", "com.realme.link",
        "com.redteamobile.redteago", "com.samsung.android.app.penup", "com.samsung.android.app.samsung_sound_tower",
        "com.samsung.android.app.watchmanager", "com.samsung.android.app.watchmanager2",
        "com.samsung.android.galaxycontinuity", "com.samsung.android.heartplugin", "com.samsung.android.modenplugin",
        "com.samsung.android.neatplugin", "com.samsung.android.oneconnect", "com.samsung.android.ringplugin",
        "com.samsung.android.samsungpay.gear", "com.samsung.android.spaymini", "com.samsung.android.waterplugin",
        "com.samsung.dockingaudio2.phone", "com.samsung.familyhub", "com.samsung.samsungband",
        "com.samsung.samsungportablessd", "com.samsung.samsungpssdplus", "com.samsung.screencolormatch",
        "com.samsung.sec.android.prd", "com.samsung.smartviewad", "com.samsung.sree", "com.samsung.washer",
        "com.sec.android.app.sbrowser", "com.sec.android.app.sbrowser.beta", "com.sec.android.app.shealth",
        "com.sec.android.av.samsungsound", "com.sec.android.easyMover", "com.sec.app.samsungprintservice",
        "com.sec.penup", "com.sec.print.mobileprint", "com.sec.samsungsoundphone", "com.vivo.ai.qianxun",
        "com.vivo.browser", "com.vivo.consumer", "com.vivo.easyshare", "com.vivo.exhealth", "com.vivo.familycare",
        "com.vivo.health", "com.vivo.hear", "com.vivo.space", "com.vivo.symmetry", "com.vivo.vhome",
        "com.vivo.visionaid", "com.vivo.vivofanclub", "com.vivo.vivotws", "com.vivo.website", "com.vivo.website.gdpr",
        "com.vmall.client", "com.xiaomi.channel", "com.xiaomi.gamecenter", "com.xiaomi.glgm.gp", "com.xiaomi.hm.health",
        "com.xiaomi.jr", "com.xiaomi.loan", "com.xiaomi.mico", "com.xiaomi.midrop", "com.xiaomi.mimobile",
        "com.xiaomi.mitv.phone.tvassistant", "com.xiaomi.router", "com.xiaomi.shop", "com.xiaomi.smarthome",
        "com.xiaomi.superhexa", "com.xiaomi.vipaccount", "com.xiaomi.wearable", "com.xiaomi.xiaoailite",
        "com.xiaomi.youpin", "net.oneplus.forums",
    )

    /** Those with a package for each product or country: for Samsung's earbuds, watches and shops. */
    private val ELSEWHERE_FAMILIES = listOf("com.samsung.accessory.", "com.samsung.wearable.", "com.samsung.android.gear", "com.samsung.ecomm",
        "com.samsung.roomspeaker3")
}

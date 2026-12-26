// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package moe.shiomi.hometint.app.ui

import android.content.Intent
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.core.net.toUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.shiomi.hometint.BuildConfig
import moe.shiomi.hometint.R
import moe.shiomi.hometint.app.Contributors
import moe.shiomi.hometint.app.Edition
import moe.shiomi.hometint.format.bestEffort

class AboutActivity : ComposeActivity() {
    override val dest get() = Dest.About

    @Composable
    override fun Content() = AboutScreen(ActivityNav(this))
}

@Composable
internal fun AboutScreen(nav: Nav) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val openSource = stringResource(R.string.open_source)
    val copyright = stringResource(R.string.copyright)
    var supporting by rememberSaveable { mutableStateOf(false) }
    // The repository's other contributors with their avatars: as cached last time, then again when that is a week old.
    val avatarPx = with(LocalDensity.current) { LIST_AVATAR.roundToPx() }
    val contributors by produceState(emptyList<Pair<Contributors.Person, ImageBitmap?>>(), avatarPx) {
        val app = ctx.applicationContext
        // (Nothing here may end the app: a cache or answer that can't be read leaves the list as it was.)
        suspend fun load() = withContext(Dispatchers.IO) {
            runCatching { Contributors.cached(app, AUTHOR_ACCOUNT).map { it to Contributors.picture(app, it, avatarPx)?.asImageBitmap() } }.getOrNull()
        }
        load()?.let { value = it }
        if (withContext(Dispatchers.IO) { runCatching { Contributors.refresh(app, AUTHOR_ACCOUNT) }.getOrDefault(false) }) load()?.let { value = it }
    }
    val support = authorSupport()
    val app = buildList {
        if (BuildConfig.REPO_URL.isNotBlank()) add("source")
        add("translation")
        add("license")
    }
    Page(title = stringResource(R.string.about), onBack = nav.back, snackbar = snackbar) {
        // The app (icon, name, version, copyright), then its author on a card of their own, then the other contributors.
        // (The version isolated left-to-right, so RTL languages keep "0.6.0 (123)" in that order.) The edition follows it
        // (both editions are called HomeTint), the copyright goes under them.
        item(key = "header") {
            AboutHeader(ltr("${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})") + "\n" + stringResource(Edition.label) + "\n" + copyright)
        }
        item(key = "author") { AuthorCard(onSupport = if (support.isEmpty()) null else ({ supporting = true })) }
        // (None to show, none loaded: no group.)
        if (contributors.isNotEmpty()) {
            item(key = "contributors:header", contentType = "header") { GroupHeader(stringResource(R.string.about_contributors)) }
            item(key = "contributors") { ContributorsCard(contributors) }
        }
        group(null, app.size) { i, shapes ->
            when (app[i]) {
                "source" -> NavItem(R.drawable.ic_code, stringResource(R.string.source_code), BuildConfig.REPO_URL, shapes) {
                    bestEffort { ctx.startActivity(Intent(Intent.ACTION_VIEW, BuildConfig.REPO_URL.toUri())) }
                }
                // A word on the wording, in the language shown now (most translations had no native speaker yet): a new
                // issue on GitHub from the translation form (.github/ISSUE_TEMPLATE/translation.yml), the language and
                // version filled in; without a repository, an e-mail to the author.
                "translation" -> {
                    val locale = LocalConfiguration.current.locales[0]
                    val edition = stringResource(Edition.label)
                    NavItem(R.drawable.ic_language, stringResource(R.string.about_translation), locale.getDisplayName(locale), shapes) {
                        val version = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) · $edition"
                        val open = if (BuildConfig.REPO_URL.isNotBlank()) {
                            fun q(s: String) = java.net.URLEncoder.encode(s, "UTF-8")
                            Intent(Intent.ACTION_VIEW, (BuildConfig.REPO_URL.trimEnd('/') + "/issues/new?template=translation.yml" +
                                "&title=" + q("[Translation] " + locale.toLanguageTag() + ": ") +
                                "&language=" + q(locale.toLanguageTag()) + "&version=" + q(version)).toUri())
                        } else {
                            Intent(Intent.ACTION_SENDTO, "mailto:".toUri())
                                .putExtra(Intent.EXTRA_EMAIL, arrayOf(CONTACT))
                                .putExtra(Intent.EXTRA_SUBJECT, "HomeTint $version translation: ${locale.toLanguageTag()}")
                        }
                        bestEffort { ctx.startActivity(open) }
                    }
                }
                // GPL "appropriate legal notices" (GPL-3.0-or-later): copyright (above), no warranty, may be shared, how to read it.
                else -> NavItem(R.drawable.ic_gavel, stringResource(R.string.license), stringResource(R.string.license_summary), shapes) {
                    nav.open(Dest.License(LicenseText.GPL.id))
                }
            }
        }
        group(openSource, COMPONENTS.size) { i, shapes ->
            val c = COMPONENTS[i]
            // (m3 Lists: a short label; what it bundles goes with the licence in the supporting text. No leading icon:
            // "a leading icon should provide a quick visual cue that relates to the item's label text", and the same
            // gavel on every component told them apart from nothing.)
            val detail = lines(c.detail, c.license.id)
            NavItem(null, c.title, detail, shapes) { nav.open(Dest.License(c.license.id)) }
        }
    }
    if (supporting) {
        SupportEntriesSheet(stringResource(R.string.about_support), support, image = { null }, onDismiss = { supporting = false }) { message ->
            scope.launch { snackbar.showSnackbar(message) }
        }
    }
}

/**
 * A component packed into the APK. About lists it (name, SPDX id); its licence page names it first with its holder and,
 * when changed, what was changed: the files' own notices are comments, which compiling drops (Apache-2.0 sections 4(b)
 * and 4(c)). English, like the licence text; the same format as NavTint's.
 */
class Component(val name: String, val holder: String, val modified: String? = null, val license: LicenseText = LicenseText.APACHE) {
    val notice get() = "$name \u2014 $holder" + (modified?.let { ". Modified: $it." } ?: "")

    /** The name without what is in brackets ("AndroidX"), for a list item's label. */
    val title get() = name.substringBefore(" (")

    /** What the name holds in brackets ("Activity 1.13.0, Core 1.18.0…"), or null. */
    val detail get() = name.substringAfter(" (", "").removeSuffix(")").ifEmpty { null }
}

/** Everything in the APK's runtime classpath plus the vendored and copied sources and what icon packs are made from; versions follow app/build.gradle.kts. */
val COMPONENTS = listOf(
    Component("Jetpack Compose 1.13.1", "The Android Open Source Project"),
    Component("Compose Material 3 1.5.0", "The Android Open Source Project"),
    Component("AndroidX (Activity 1.13.1, Core 1.20.0, Lifecycle 2.10.0, Window 1.5.1 and their dependencies)", "The Android Open Source Project"),
    Component("Kotlin standard library 2.5.0", "JetBrains s.r.o."),
    Component("kotlinx.coroutines 1.9.0", "JetBrains s.r.o. and Kotlin Programming Language contributors"),
    Component("kotlinx.serialization 1.7.3", "JetBrains s.r.o. and Kotlin Programming Language contributors"),
    Component("Material Color Utilities (Java)", "Google LLC", "included as source with package names changed and Error Prone annotations removed"),
    Component("Material Symbols", "Google LLC", "tint attribute removed"),
    Component("libxposed service and interface 102.0.0", "libxposed"),
    Component("JSpecify 1.0.0", "The JSpecify Authors"),
    Component("JetBrains Java Annotations 23.0.0", "JetBrains s.r.o."),
    Component("Guava listenablefuture 1.0 (empty placeholder)", "The Guava Authors"),
    Component("ZXing core 3.6.0", "ZXing authors"),
    // (In the APK as files, assets/iconpack/: the pack app its icon packs are made from, and the project one is exported as.)
    Component("Material Components for Android 1.14.0 (in the icon packs HomeTint makes)", "Google LLC"),
    Component("Gradle Wrapper (in exported icon pack projects)", "Gradle, Inc."),
)

/** The author's public contact (the privacy policy's), for word on translations. */
private const val CONTACT = "mio@shiomi.moe"


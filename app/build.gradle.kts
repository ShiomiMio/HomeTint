// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
import java.time.LocalDateTime
import java.util.Properties
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import org.jetbrains.kotlin.gradle.plugin.getKotlinPluginVersion

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

val versionNameProp = providers.gradleProperty("hometint.versionName").get()
val versionCodeProp = providers.gradleProperty("hometint.versionCode").get().toInt()
val repoUrl = providers.gradleProperty("hometint.repoUrl").orElse("").get()
// The community server new installs start with (docs/COMMUNITY.md); empty: none until the user adds one.
val communityServer = providers.gradleProperty("hometint.communityServer").orElse("").get()
// Checking GitHub for newer versions and installing them (AppUpdates); false for a build a store updates.
val selfUpdate = providers.gradleProperty("hometint.selfUpdate").orElse("true").get().toBooleanStrict()

// Release signing: keystore.properties (local, untracked) or environment variables (CI).
val signingProps = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.isFile) f.inputStream().use { load(it) }
}
fun signingValue(key: String, env: String): String? = signingProps.getProperty(key) ?: System.getenv(env)

android {
    namespace = "moe.shiomi.hometint"
    // Android 17 QPR2 (API 37.2): the platform the latest androidx libraries compile against.
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }

    defaultConfig {
        applicationId = "moe.shiomi.hometint"
        minSdk = 31
        targetSdk = 37
        versionCode = versionCodeProp
        versionName = versionNameProp
        buildConfigField("String", "REPO_URL", "\"$repoUrl\"")
        // The community server new installs list first (empty: the user adds one); the community can be switched off.
        buildConfigField("String", "COMMUNITY_SERVER", "\"$communityServer\"")
        buildConfigField("boolean", "SELF_UPDATE", "$selfUpdate")
    }

    // Two editions from the same code, both named HomeTint (About says which): "lsposed" is the LSPosed module with
    // its launcher-side and root features; "noroot" leaves those out entirely (no module files, no hook code, no
    // root calls: R8 drops what nothing reaches) and has its own package, so both can be installed. Icon packs, icon
    // libraries, the community and backups are the same in both; a backup moves settings from one to the other.
    flavorDimensions += "edition"
    productFlavors {
        create("lsposed") {
            dimension = "edition"
            buildConfigField("boolean", "MODULE", "true")
            buildConfigField("String", "OTHER_EDITION", "\"moe.shiomi.hometint.noroot\"")
            proguardFile("proguard-lsposed.pro")
        }
        create("noroot") {
            dimension = "edition"
            applicationIdSuffix = ".noroot"
            buildConfigField("boolean", "MODULE", "false")
            buildConfigField("String", "OTHER_EDITION", "\"moe.shiomi.hometint\"")
        }
    }

    androidResources {
        localeFilters += listOf(
            "en", "en-rGB", "zh-rCN", "zh-rTW", "zh-rHK", "ja", "ko", "de", "es", "fr", "pt-rBR", "ru", "tr", "ar", "vi", "in",
        )
    }

    signingConfigs {
        create("release") {
            val store = signingValue("storeFile", "HOMETINT_STORE_FILE")
            if (store != null) {
                storeFile = rootProject.file(store)
                storePassword = signingValue("storePassword", "HOMETINT_STORE_PASSWORD")
                keyAlias = signingValue("keyAlias", "HOMETINT_KEY_ALIAS")
                keyPassword = signingValue("keyPassword", "HOMETINT_KEY_PASSWORD")
            }
        }
    }

    // JVM unit tests of logic that needs no device (the system icon files' manifest and script).
    testOptions {
        unitTests.isReturnDefaultValues = true
    }

    buildTypes {
        release {
            // (No git revision in the APK: the same source gives the same bytes from a clone, a worktree or a tarball.)
            vcsInfo.include = false
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // (Without the release key: unsigned, as F-Droid builds it before it puts the published APK's signature on it.)
            val release = signingConfigs.getByName("release")
            signingConfig = if (release.storeFile != null) release else null
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        buildConfig = true
        compose = true
    }

    packaging {
        dex {
            // (Compressed: the APK is downloaded from GitHub as it is, by the app's own updates too; stored, as is usual
            // from Android 9 on, it is half as large again. The phone keeps an unpacked copy beside it.)
            useLegacyPackaging = true
        }
        resources {
            excludes += setOf("META-INF/*.version", "META-INF/**/LICENSE*", "kotlin/**", "DebugProbesKt.bin")
        }
        jniLibs {
            // androidx.graphics:graphics-path's prebuilt library is packaged as shipped (stripping needs the NDK,
            // and without it AGP only reports that it packaged it as is).
            keepDebugSymbols += "**/libandroidx.graphics.path.so"
        }
    }

    lint {
        // ColorResourcesOverride is MDC's own (restricted) entry for applying a generated colour scheme.
        disable += setOf("RestrictedApi")
        // (The same words in different places are separate strings on purpose: each is translated for its place.)
        disable += setOf("DuplicateStrings")
        // Lint warnings fail the build like compiler warnings (see the root build.gradle.kts).
        warningsAsErrors = !providers.gradleProperty("hometint.allowWarnings").isPresent
        abortOnError = true
        // (Every check, those off by default too.)
        checkAllWarnings = true
    }
}

dependencies {
    compileOnly(libs.libxposed.api)
    // LSPosed's service client (and the provider LSPosed reaches the app through): packaged in the LSPosed edition only.
    // The no-root edition compiles against it, but its code never reaches it (Edition.MODULE), so R8 has nothing to keep.
    compileOnly(libs.libxposed.service)
    "lsposedImplementation"(libs.libxposed.service)
    implementation(libs.androidx.core.ktx)
    // Settings UI: Compose Material 3 Expressive. The BOM pins Compose core; material3 1.5 carries the
    // Expressive components (SegmentedListItem, AppBarWithSearch, flexible app bars, ButtonGroup).
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.material3)
    implementation(libs.compose.foundation)
    implementation(libs.compose.ui)
    implementation(libs.androidx.activity.compose)
    // Fold / hinge position, so two panes split at a separating hinge.
    implementation(libs.androidx.window)
    // Colour specs 2021/2025/2026 (vendored material-color-utilities, Apache-2.0).
    implementation(project(":mcu"))
    // Library format and input checks (shared with the community server).
    implementation(project(":format"))
    // Writing and signing exported icon packs (binary XML, resource table, APK signature v2).
    implementation(project(":apk"))
    // Reading the QR Code in a payment code picture, so the code is kept as its text (Apache-2.0). Reading only: codes
    // are drawn by :format's own QrCode.
    implementation(libs.zxing.core)
    testImplementation(libs.junit)
    // The real org.json for unit tests (android.jar only has empty stand-ins there); never part of the app.
    testImplementation(libs.org.json)
}

// The hook and its shared core are Java: all of javac's checks, except "classfile" (libxposed's API jar refers to an
// annotation it doesn't ship) and detached doc comments (AGP's generated BuildConfig starts with one). javac knows the
// "dangling-doc-comments" check from JDK 23; older ones (the build needs 17) refuse the name.
tasks.withType<JavaCompile>().configureEach {
    val dangling = if (JavaVersion.current().majorVersion.toInt() >= 23) ",-dangling-doc-comments" else ""
    options.compilerArgs.add("-Xlint:all,-classfile$dangling")
}

// The template exported icon packs are made from (iconpack/): its release APK, into the assets as iconpack/template.apk
// (read by app/data/IconPackExport.kt, which keeps its code and resources).
abstract class IconPackTemplate : DefaultTask() {
    @get:InputFile
    abstract val apk: RegularFileProperty

    @get:OutputDirectory
    abstract val out: DirectoryProperty

    @TaskAction
    fun copy() {
        val dir = out.get().asFile.resolve("iconpack").apply { mkdirs() }
        // (Opened once to be sure it is an APK with code and resources.)
        ZipFile(apk.get().asFile).use { z ->
            check(z.getEntry("classes.dex") != null && z.getEntry("resources.arsc") != null) { "not a template APK: ${apk.get().asFile}" }
        }
        apk.get().asFile.copyTo(dir.resolve("template.apk"), overwrite = true)
    }
}

val iconPackTemplate = tasks.register<IconPackTemplate>("iconPackTemplate") {
    dependsOn(":iconpack:assembleRelease")
    apk.set(rootProject.layout.projectDirectory.file("iconpack/build/outputs/apk/release/iconpack-release-unsigned.apk"))
}

// The template as an Android project, into the assets as iconpack/project.zip (read by app/data/IconPackProject.kt,
// which adds a pack's own files): its sources, the project files in iconpack/project (".in" files are filled in per
// pack; @AGP@ and @KOTLIN@ here), its licence and Gradle's wrapper. Entries in a fixed order with a fixed time: the same sources make
// the same zip.
abstract class IconPackProjectZip : DefaultTask() {
    /** Folders by their place in the project ("" = its root). */
    @get:Input
    abstract val dirs: MapProperty<String, String>

    /** Single files by their path in the project. */
    @get:Input
    abstract val single: MapProperty<String, String>

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sources: ConfigurableFileCollection

    @get:Input
    abstract val agp: Property<String>

    @get:Input
    abstract val kotlin: Property<String>

    @get:OutputDirectory
    abstract val out: DirectoryProperty

    @TaskAction
    fun zip() {
        val files = sortedMapOf<String, File>()
        for ((into, dir) in dirs.get()) File(dir).walkTopDown().filter { it.isFile }.forEach {
            files[into + it.relativeTo(File(dir)).invariantSeparatorsPath] = it
        }
        for ((name, f) in single.get()) files[name] = File(f)
        val zip = out.get().asFile.resolve("iconpack").apply { mkdirs() }.resolve("project.zip")
        ZipOutputStream(zip.outputStream()).use { z ->
            for ((name, f) in files) {
                check(f.isFile) { "missing: $f" }
                var bytes = f.readBytes()
                if (name.endsWith(".in")) bytes = bytes.toString(Charsets.UTF_8).replace("@AGP@", agp.get()).replace("@KOTLIN@", kotlin.get()).toByteArray()
                // (1980-01-01 00:00 as the zip writes it whatever the build machine's time zone: builds anywhere give the same bytes.)
                z.putNextEntry(ZipEntry(name).apply { timeLocal = LocalDateTime.of(1980, 1, 1, 0, 0) })
                z.write(bytes)
                z.closeEntry()
            }
        }
    }
}

val iconPackProject = tasks.register<IconPackProjectZip>("iconPackProject") {
    val root = rootProject.layout.projectDirectory
    val dirs = mapOf("" to "iconpack/project", "app/src/main/java/" to "iconpack/src/main/java", "app/src/main/res/" to "iconpack/src/main/res")
    val single = mapOf(
        "app/proguard-rules.pro" to "iconpack/proguard-rules.pro", "LICENSE" to "iconpack/LICENSE", "NOTICE" to "iconpack/NOTICE",
        "gradlew" to "gradlew", "gradlew.bat" to "gradlew.bat", "gradle/wrapper/gradle-wrapper.jar" to "gradle/wrapper/gradle-wrapper.jar",
        "gradle/wrapper/gradle-wrapper.properties" to "gradle/wrapper/gradle-wrapper.properties",
    )
    this.dirs.set(dirs.mapValues { root.dir(it.value).asFile.path })
    this.single.set(single.mapValues { root.file(it.value).asFile.path })
    sources.from(dirs.values.map { root.dir(it) }, single.values.map { root.file(it) })
    agp.set(com.android.Version.ANDROID_GRADLE_PLUGIN_VERSION)
    kotlin.set(getKotlinPluginVersion())
}

androidComponents {
    onVariants { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(iconPackTemplate, IconPackTemplate::out)
        variant.sources.assets?.addGeneratedSourceDirectory(iconPackProject, IconPackProjectZip::out)
    }
}

// Some unit tests read sources and data files rather than compiled classes (the hook code against
// tools/hook_targets.json, the export's resource names against the icon pack template, the language lists): those
// files are inputs too, or a change to them alone would leave the test task up to date and unrun.
tasks.withType<Test>().configureEach {
    inputs.dir(layout.projectDirectory.dir("src/main")).withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.dir(rootProject.layout.projectDirectory.dir("iconpack/src/main/res")).withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.dir(rootProject.layout.projectDirectory.dir("iconpack/project")).withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.file(rootProject.layout.projectDirectory.file("tools/hook_targets.json")).withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.file(rootProject.layout.projectDirectory.file("iconpack/build.gradle.kts")).withPathSensitivity(PathSensitivity.RELATIVE)
}

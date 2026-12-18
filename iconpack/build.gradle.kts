// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 汐見未央 (ShiomiMio). HomeTint's icon pack template, under its own licence (see iconpack/LICENSE).
//
// ":iconpack": the template every icon pack HomeTint exports is made from: its Material 3 Expressive page and small
// dialog (MDC Views: the pack, the launchers it can be chosen in, hiding its launcher entry, a way back to HomeTint,
// about, guide, the icons). The app
// ships this build's APK (see app/build.gradle.kts); on the phone it keeps its code and resources, writes each pack's
// own manifest, renames the resource table to the pack's package and adds the icons (app/data/IconPackExport.kt).
plugins {
    id("com.android.application")
}

android {
    lint {
        // (The same words in different places are separate strings on purpose: each is translated for its place.)
        disable += setOf("DuplicateStrings")
        // Lint warnings fail the build like compiler warnings (see the root build.gradle.kts).
        warningsAsErrors = !providers.gradleProperty("hometint.allowWarnings").isPresent
        abortOnError = true
        // (Every check, those off by default too.)
        checkAllWarnings = true
    }
    namespace = "moe.shiomi.hometint.iconpack"
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }

    defaultConfig {
        applicationId = "moe.shiomi.hometint.iconpack.template"
        minSdk = 31
        targetSdk = 37
        versionCode = 1
        versionName = "1"
    }

    // The languages HomeTint has (the libraries bring many more).
    androidResources {
        localeFilters += listOf(
            "en", "en-rGB", "zh-rCN", "zh-rTW", "zh-rHK", "ja", "ko", "de", "es", "fr", "pt-rBR", "ru", "tr", "ar", "vi", "in",
        )
    }

    buildTypes {
        release {
            // (No git revision in the APK: the same source gives the same bytes from a clone, a worktree or a tarball.)
            vcsInfo.include = false
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

// Every javac warning, as in the app (class-file notes from the libraries left out).
tasks.withType<JavaCompile>().configureEach {
    options.compilerArgs.add("-Xlint:all,-classfile")
}

// The old split stdlib artifacts are empty since Kotlin 1.8 (merged into kotlin-stdlib); the library BOM still names them.
configurations.configureEach {
    exclude(group = "org.jetbrains.kotlin", module = "kotlin-stdlib-common")
    exclude(group = "org.jetbrains.kotlin", module = "kotlin-stdlib-jdk7")
    exclude(group = "org.jetbrains.kotlin", module = "kotlin-stdlib-jdk8")
}

dependencies {
    // Material Components (Material 3 Expressive themes and components for Views). The exported Android project
    // (project/app/build.gradle.kts.in) names the same version (IconPackProjectTest).
    implementation(libs.material)
}

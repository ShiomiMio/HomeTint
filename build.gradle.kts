// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
buildscript {
    dependencies {
        // AGP 9 compiles Kotlin itself; this pins the Kotlin version it uses.
        classpath(libs.kotlin.gradle.plugin)
    }
}

plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.compose) apply false
}

val versionName = providers.gradleProperty("hometint.versionName").get()
val versionCode = providers.gradleProperty("hometint.versionCode").get()

// The release, one APK per edition: dist/HomeTint-v<version>.apk is the LSPosed edition (a plain LSPosed module: the app
// is all of it), dist/HomeTint-v<version>-noroot.apk the no-root edition. Without the release key they are unsigned, which
// their names then say.
val distApk = tasks.register<Copy>("distApk") {
    group = "distribution"
    dependsOn(":app:assembleLsposedRelease", ":app:assembleNorootRelease")
    val apks = project(":app").layout.buildDirectory.dir("outputs/apk")
    for ((edition, suffix) in listOf("lsposed" to "", "noroot" to "-noroot")) for (signed in listOf("", "-unsigned")) {
        from(apks.map { it.file("$edition/release/app-$edition-release$signed.apk") }) { rename { "HomeTint-v$versionName$suffix$signed.apk" } }
    }
    into(layout.projectDirectory.dir("dist"))
}

// Everything CI checks, in one command: `./gradlew verify` (unit tests of every module, Android Lint of both editions
// and of the icon pack template). Run it before a pull request.
tasks.register("verify") {
    group = "verification"
    description = "Runs every module's unit tests and Android Lint, as CI does."
    dependsOn(
        ":format:test", ":apk:test", ":libtools:test", ":server:test",
        ":app:testLsposedDebugUnitTest", ":app:testNorootDebugUnitTest",
        ":app:lintNorootDebug", ":app:lintLsposedDebug", ":iconpack:lintRelease",
    )
}

// A compiler warning fails the build, so the project stays free of them; `-Phometint.allowWarnings` lets them through
// for a local experiment.
val allowWarnings = providers.gradleProperty("hometint.allowWarnings").isPresent
subprojects {
    tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompilationTask<*>>().configureEach {
        compilerOptions.allWarningsAsErrors.set(!allowWarnings)
        // (Kotlin's extra checks too: redundant modifiers, unused results and the like.)
        compilerOptions.extraWarnings.set(true)
    }
    tasks.withType<JavaCompile>().configureEach {
        if (!allowWarnings) options.compilerArgs.add("-Werror")
    }
}

// A failed test says why in full (message and stack), also on CI where there is no report to open.
subprojects {
    tasks.withType<Test>().configureEach {
        testLogging {
            events("failed")
            exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
        }
    }
}

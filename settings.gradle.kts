// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "HomeTint"
// The library format and input checks, shared by the app and the community server.
include(":format")
// The community server (docs/COMMUNITY.md, docs/SELF_HOSTING.md); not part of the app.
include(":server")
// Command-line tools for library authors: check, pack (optimise + dedupe), unpack, init, preview (docs/LIBRARY_TOOLS.md).
include(":libtools")
// Vendored material-color-utilities (Apache-2.0), plain Java in a module of its own; see third_party/. The app themes
// itself with it and libtools' preview colours Monet icons with it.
include(":mcu")
project(":mcu").projectDir = file("third_party/material-color-utilities")
// `-Phometint.serverOnly=true` (or HOMETINT_SERVER_ONLY=1): the server and the format it checks only, so it builds where
// there is no Android SDK (server/Dockerfile).
val serverOnly = providers.gradleProperty("hometint.serverOnly").orNull == "true" || System.getenv("HOMETINT_SERVER_ONLY") == "1"
if (!serverOnly) {
    include(":app")
    // Writes and signs icon pack APKs on the phone (binary XML, resource table, APK signature v2); plain Kotlin.
    include(":apk")
    // The code inside every exported icon pack (only its classes.dex is used; see iconpack/build.gradle.kts).
    include(":iconpack")
}

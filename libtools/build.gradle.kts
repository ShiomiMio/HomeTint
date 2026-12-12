// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
//
// ":libtools": the icon library tool for creators (docs/LIBRARY_TOOLS.md): check a library the way HomeTint reads it,
// pack it as small as it can be (lossless PNGs, aliases for shared pictures), unpack it for editing, start a new one.
// Plain Kotlin on the JDK, the same ":format" code the app and the community server use. `gradlew :libtools:libtoolsJar`
// builds one runnable jar (libtools/build/libs/hometint-libtools.jar).
plugins {
    kotlin("jvm")
    application
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

application {
    mainClass.set("moe.shiomi.hometint.libtools.MainKt")
    applicationName = "hometint-libtools"
}

dependencies {
    implementation(project(":format"))
    implementation(project(":mcu"))
    testImplementation(libs.junit)
}

val toolVersion = providers.gradleProperty("hometint.versionName").get()

// One jar with everything it needs (the Kotlin standard library and ":format"); its version in the manifest.
val libtoolsJar = tasks.register<Jar>("libtoolsJar") {
    group = "distribution"
    archiveFileName.set("hometint-libtools.jar")
    manifest {
        attributes["Main-Class"] = "moe.shiomi.hometint.libtools.MainKt"
        attributes["Implementation-Title"] = "HomeTint library tools"
        attributes["Implementation-Version"] = toolVersion
    }
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
    from(sourceSets.main.get().output)
    dependsOn(configurations.runtimeClasspath)
    from({ configurations.runtimeClasspath.get().filter { it.name.endsWith(".jar") }.map { zipTree(it) } }) {
        exclude("META-INF/*.SF", "META-INF/*.DSA", "META-INF/*.RSA", "META-INF/versions/**", "META-INF/*.kotlin_module")
    }
}

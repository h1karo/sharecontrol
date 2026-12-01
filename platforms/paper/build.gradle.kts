// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.shadow)
}

kotlin {
    jvmToolchain(25)
}

dependencies {
    implementation(project(":core"))
    implementation(project(":command-api"))
    implementation(project(":messages"))
    implementation(project(":runtime-api"))
    implementation(project(":updates"))
    implementation(libs.guice)
    implementation(libs.adventure.nbt) {
        // Paper supplies Adventure's shared classes. Bundle only the NBT codec.
        isTransitive = false
    }
    compileOnly(libs.paper.api)
    testImplementation(libs.paper.api)
}

val paperApi = libs.versions.paper.get()
val paperApiVersion =
    checkNotNull(Regex("(\\d+\\.\\d+(?:\\.\\d+)?)\\.build\\.[1-9]\\d*-stable").matchEntire(paperApi)) {
        "Expected a pinned stable Paper API version, got $paperApi"
    }.groupValues[1]

val guiceJar =
    configurations.getByName("runtimeClasspath").elements.map { artifacts ->
        artifacts
            .map { it.asFile }
            .single { it.name.startsWith("guice-") && it.extension == "jar" }
    }

tasks.processResources {
    from(rootProject.file("LICENSE")) {
        into("META-INF")
    }

    val pluginVersion = project.version.toString()
    inputs.property("pluginVersion", pluginVersion)
    inputs.property("paperApiVersion", paperApiVersion)
    filesMatching("plugin.yml") {
        expand("pluginVersion" to pluginVersion, "paperApiVersion" to paperApiVersion)
    }
}

tasks.shadowJar {
    archiveFileName.set("ShareControl-Paper$paperApiVersion.jar")

    from(guiceJar.map { project.zipTree(it) }) {
        include("META-INF/LICENSE")
        eachFile {
            path = "META-INF/third-party/guice/LICENSE"
        }
        includeEmptyDirs = false
    }

    relocate("net.kyori.adventure.nbt", "ru.h1karo.sharecontrol.libs.adventure.nbt")

    filesMatching("META-INF/*.kotlin_module") {
        duplicatesStrategy = DuplicatesStrategy.INCLUDE
    }
}

tasks.jar {
    // Gradle uses the thin JAR on the test analysis classpath.
    destinationDirectory.set(layout.buildDirectory.dir("intermediates/jar"))
}

tasks.test {
    systemProperty("sharecontrol.version", project.version.toString())
}

listOf("verifyOnServer", "verifyDevOnPaper").forEach { taskName ->
    tasks.register<Exec>(taskName) {
        group = "verification"
        description = "Loads the built JAR on each supported Paper version and checks startup and shutdown."
        val releaseVersion = providers.gradleProperty("releaseVersion").orNull
        val expectedVersion = releaseVersion ?: project.version.toString()
        val expectDevelopment = releaseVersion == null || taskName == "verifyDevOnPaper"
        val pluginJar = tasks.shadowJar.flatMap { it.archiveFile }
        inputs.file(pluginJar)
        workingDir(rootProject.projectDir)
        commandLine("node", "scripts/release/check-paper.mjs", pluginJar.get().asFile, expectedVersion)
        doFirst {
            check(!expectDevelopment || expectedVersion.endsWith("-dev")) {
                "Expected a development version, got $expectedVersion"
            }
        }
    }
}

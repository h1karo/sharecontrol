// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

plugins {
    base
    alias(libs.plugins.kover)
    alias(libs.plugins.ktlint)
    alias(libs.plugins.detekt) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.shadow) apply false
}

val releaseVersion = providers.gradleProperty("releaseVersion").orNull
val releaseVersionPattern = Regex("""([3-9]|[1-9][0-9]+)\.(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)""")
if (releaseVersion != null) {
    val rehearsal = releaseVersion == "1.2.3" && providers.gradleProperty("rehearseRelease").orNull == "true"
    require(rehearsal || releaseVersionPattern.matches(releaseVersion)) {
        "releaseVersion must be X.Y.Z with a major version of 3 or higher (received $releaseVersion)"
    }
}

val projectVersion =
    releaseVersion ?: run {
        val latestRelease =
            if (rootDir.resolve(".git").exists()) {
                providers
                    .exec {
                        workingDir(rootDir)
                        commandLine("git", "for-each-ref", "--merged=HEAD", "--format=%(refname:lstrip=2)", "refs/tags/v*")
                    }.standardOutput.asText
                    .get()
                    .lineSequence()
                    .mapNotNull { releaseVersionPattern.matchEntire(it.removePrefix("v")) }
                    .maxWithOrNull(
                        compareBy(
                            { it.groupValues[1].toBigInteger() },
                            { it.groupValues[2].toBigInteger() },
                            { it.groupValues[3].toBigInteger() },
                        ),
                    )
            } else {
                null
            }

        if (latestRelease == null) {
            "3.0.0-dev"
        } else {
            val (major, minor, patch) = latestRelease.destructured
            "$major.$minor.${patch.toBigInteger().inc()}-dev"
        }
    }

val ktlintVersion = libs.versions.ktlint

allprojects {
    apply(plugin = "org.jlleitschuh.gradle.ktlint")
    ktlint {
        version.set(ktlintVersion)
    }

    group = "ru.h1karo.sharecontrol"
    version = projectVersion
}

dependencies {
    kover(project(":command-api"))
    kover(project(":core"))
    kover(project(":messages"))
    kover(project(":paper"))
    kover(project(":runtime-api"))
    kover(project(":updates"))
}

val platformsDirectory = rootDir.resolve("platforms").toPath()
val sharedProjects = subprojects.filterNot { it.projectDir.toPath().startsWith(platformsDirectory) }
tasks.register("checkShared") {
    group = "verification"
    description = "Runs checks for the root project and shared modules."
    dependsOn(tasks.check, sharedProjects.map { "${it.path}:check" })
}

subprojects {
    pluginManager.withPlugin("org.jetbrains.kotlin.jvm") {
        apply(plugin = "dev.detekt")
        apply(plugin = "org.jetbrains.kotlinx.kover")

        tasks.named("check") {
            dependsOn("detektMain", "detektTest")
        }

        dependencies {
            add("testImplementation", platform(libs.junit.bom))
            add("testImplementation", libs.junit.jupiter)
            add("testRuntimeOnly", libs.junit.platform.launcher)
        }

        tasks.withType<Test>().configureEach {
            useJUnitPlatform()
            if (File.separatorChar == '\\' && temporaryDir.path.any { it.code > 127 }) {
                // Windows can lose non-ASCII characters in absolute paths passed as Java agent options.
                doFirst {
                    val provider = jvmArgumentProviders.single { it is Named && it.name == "koverArgumentsProvider" }
                    val arguments =
                        provider.asArguments().map { argument ->
                            val settings = File(argument.substringAfter("=file:")).relativeTo(workingDir)
                            "${argument.substringBefore("=file:")}=file:$settings"
                        }
                    jvmArgumentProviders.remove(provider)
                    jvmArgs(arguments)
                }
            }
        }
    }
}

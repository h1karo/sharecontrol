// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

plugins {
    alias(libs.plugins.kotlin.jvm)
}

kotlin {
    jvmToolchain(25)
}

dependencies {
    implementation(libs.guice)
    implementation(libs.gson)
    implementation(project(":command-api"))
    implementation(project(":messages"))
    implementation(project(":runtime-api"))
}

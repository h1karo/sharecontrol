// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

dependencyResolutionManagement {
    repositories {
        mavenCentral()
        maven("https://repo.papermc.io/repository/maven-public/")
    }
}

rootProject.name = "ShareControl"
include(":command-api", ":core", ":messages", ":paper", ":runtime-api", ":updates")
project(":paper").projectDir = file("platforms/paper")

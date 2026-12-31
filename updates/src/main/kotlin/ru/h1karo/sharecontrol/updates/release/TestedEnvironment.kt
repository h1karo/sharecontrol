// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.updates.release

data class TestedEnvironment(
    val minecraftVersion: String,
    val platform: PlatformVersion,
    val javaRuntime: String,
)

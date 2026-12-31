// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.updates.release

data class SelectionInput(
    val platform: PlatformVersion,
    val minecraftVersion: String,
    val javaFeature: Int,
    val channel: String,
    val installedVersion: String,
)

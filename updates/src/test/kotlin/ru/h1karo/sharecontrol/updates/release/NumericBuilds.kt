// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.updates.release

internal val numericBuilds =
    PlatformVersionCompatibility { tested, running ->
        val testedBuild = tested.toInt()
        val runningBuild = running.toInt()
        testedBuild.takeIf { it <= runningBuild }
    }

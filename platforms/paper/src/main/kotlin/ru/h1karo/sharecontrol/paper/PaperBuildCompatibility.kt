// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper

import ru.h1karo.sharecontrol.updates.PlatformVersionCompatibility

/** Treats an upstream Paper build as compatible with that build and later builds. */
internal object PaperBuildCompatibility : PlatformVersionCompatibility {
    override fun matches(
        testedVersion: String,
        runningVersion: String,
    ): Boolean {
        val testedBuild = parsePaperBuild(testedVersion)
        val runningBuild = parsePaperBuild(runningVersion)

        return testedBuild != null && runningBuild != null && testedBuild <= runningBuild
    }
}

private fun parsePaperBuild(version: String): Int? =
    version.toIntOrNull()?.takeIf { build ->
        build > 0 && build.toString() == version
    }

// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.updates

import ru.h1karo.sharecontrol.updates.release.PlatformVersionCompatibility

/** Prefers the highest tested upstream Paper build at or below the running build. */
internal object PaperBuildCompatibility : PlatformVersionCompatibility {
    override fun validateTestedVersion(testedVersion: String) {
        requireNotNull(parsePaperBuild(testedVersion)) {
            "Tested Paper build ID is invalid"
        }
    }

    override fun rank(
        testedVersion: String,
        runningVersion: String,
    ): Int? {
        val testedBuild = parsePaperBuild(testedVersion)
        val runningBuild = parsePaperBuild(runningVersion)

        return if (testedBuild != null && runningBuild != null && testedBuild <= runningBuild) {
            testedBuild
        } else {
            null
        }
    }
}

private fun parsePaperBuild(version: String): Int? =
    version.toIntOrNull()?.takeIf { build ->
        build > 0 && build.toString() == version
    }

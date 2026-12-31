// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.updates.release

/**
 * Ranks tested platform versions for one running platform version.
 *
 * Return null for an incompatible or invalid version pair. Higher values are preferred and
 * equal values are equally suitable. Ranks are compared only within one release after the shared
 * selector checks Minecraft, platform type and Java. Platforms without a policy use exact matches.
 */
fun interface PlatformVersionCompatibility {
    /**
     * Validates a platform version recorded in release evidence before compatibility filtering.
     *
     * Implementations can reject malformed metadata for platforms they recognize. A valid version
     * that does not support the running version should still produce no rank.
     */
    fun validateTestedVersion(testedVersion: String) = Unit

    fun rank(
        testedVersion: String,
        runningVersion: String,
    ): Int?
}

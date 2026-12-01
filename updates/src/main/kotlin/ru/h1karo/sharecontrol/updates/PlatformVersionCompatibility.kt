// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.updates

/**
 * Decides whether a tested platform version covers the running platform version.
 *
 * Implementations return false for versions they cannot compare. Unknown platform types use exact
 * string equality, so adding a new platform never broadens compatibility implicitly.
 */
fun interface PlatformVersionCompatibility {
    fun matches(
        testedVersion: String,
        runningVersion: String,
    ): Boolean
}

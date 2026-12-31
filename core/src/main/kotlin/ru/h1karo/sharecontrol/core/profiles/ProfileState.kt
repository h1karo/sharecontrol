// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.core.profiles

data class ProfileState(
    val activeMode: ProfileMode?,
    val usableProfile: Boolean,
    val pendingOrQuarantined: Boolean,
) {
    val ready: Boolean
        get() = usableProfile && !pendingOrQuarantined

    val admittedSpectator: Boolean
        get() = !pendingOrQuarantined && activeMode == ProfileMode.SPECTATOR

    fun readyFor(mode: ProfileMode): Boolean = ready && activeMode == mode
}

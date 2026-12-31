// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.updates

data class UpdateSettings(
    val backgroundChecks: Boolean = true,
    val intervalMinutes: Int = 360,
    val notifyOnJoin: Boolean = true,
) {
    init {
        require(intervalMinutes > 0)
    }
}

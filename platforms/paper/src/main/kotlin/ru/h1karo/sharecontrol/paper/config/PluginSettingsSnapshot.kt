// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.config

import ru.h1karo.sharecontrol.messages.LocaleSettings
import ru.h1karo.sharecontrol.updates.UpdateSettings

/** All feature settings validated from the same configuration. */
data class PluginSettingsSnapshot(
    val worlds: WorldPolicies,
    val locales: LocaleSettings,
    val updates: UpdateSettings,
) {
    companion object {
        fun recovery(): PluginSettingsSnapshot =
            PluginSettingsSnapshot(
                worlds = WorldPolicies.recovery(),
                locales = LocaleSettingsReader.defaults,
                updates = UpdateSettings(backgroundChecks = false, notifyOnJoin = false),
            )
    }
}

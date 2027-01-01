// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.config

import ru.h1karo.sharecontrol.updates.UpdateSettings

/** Strictly parses the versioned plugin YAML without depending on Bukkit runtime state. */
class PluginConfigurationReader {
    /** @throws PluginConfigurationException if YAML parsing or section validation fails. */
    fun read(yaml: String): PluginSettingsSnapshot {
        val root = parseRoot(yaml)
        rejectUnknownKeys(root, ROOT_KEYS, "$")

        val version =
            root["config-version"] as? Int
                ?: invalid("config-version", "expected an integer")
        if (version != CONFIG_VERSION) {
            invalid("config-version", "unsupported version $version, expected $CONFIG_VERSION")
        }

        return PluginSettingsSnapshot(
            worlds = WorldPoliciesReader.read(root),
            locales = LocaleSettingsReader.read(root, yaml),
            updates = readUpdates(root),
        )
    }

    private fun readUpdates(root: Map<String, *>): UpdateSettings {
        val defaults = UpdateSettings()
        if ("updates" !in root) {
            return defaults
        }

        val updates = section(root["updates"], "updates")
        rejectUnknownKeys(updates, UPDATE_KEYS, "updates")

        fun flag(
            key: String,
            default: Boolean,
        ): Boolean {
            if (key !in updates) {
                return default
            }

            return updates[key] as? Boolean ?: invalid("updates.$key", "expected a boolean")
        }

        val minutes =
            if ("interval-minutes" in updates) {
                (updates["interval-minutes"] as? Int)?.takeIf { it > 0 }
                    ?: invalid("updates.interval-minutes", "expected a positive integer")
            } else {
                defaults.intervalMinutes
            }

        return UpdateSettings(
            backgroundChecks = flag("background-checks", defaults.backgroundChecks),
            intervalMinutes = minutes,
            notifyOnJoin = flag("notify-on-join", defaults.notifyOnJoin),
        )
    }

    private companion object {
        const val CONFIG_VERSION = 1
        val ROOT_KEYS = setOf("config-version", "locale", "defaults", "worlds", "updates")
        val UPDATE_KEYS = setOf("background-checks", "interval-minutes", "notify-on-join")
    }
}

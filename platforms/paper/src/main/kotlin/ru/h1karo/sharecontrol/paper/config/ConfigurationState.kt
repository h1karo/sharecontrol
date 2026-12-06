// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.config

/** Provides one complete settings snapshot to server and connection threads. */
internal interface PluginSettings {
    val current: WorldPolicySnapshot
}

internal class ConfigurationState : PluginSettings {
    @Volatile
    override var current: WorldPolicySnapshot = WorldPolicySnapshot.recovery()
        private set

    fun publish(snapshot: WorldPolicySnapshot) {
        current = snapshot
    }
}

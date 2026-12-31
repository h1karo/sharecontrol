// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.worldpolicy

import com.google.inject.Inject
import org.bukkit.plugin.java.JavaPlugin
import ru.h1karo.sharecontrol.paper.bootstrap.CreativeAdmission
import ru.h1karo.sharecontrol.paper.bootstrap.SavedPlayerMode
import ru.h1karo.sharecontrol.paper.bootstrap.readInitialPlayerMode
import ru.h1karo.sharecontrol.paper.config.PluginSettings
import ru.h1karo.sharecontrol.paper.lifecycle.ListenerGroup
import ru.h1karo.sharecontrol.runtime.LifecycleComponent

internal class WorldPolicyLifecycle
    @Inject
    constructor(
        private val plugin: JavaPlugin,
        private val settings: PluginSettings,
    ) : LifecycleComponent {
        private val group = ListenerGroup(plugin)

        override fun start() {
            group.attach {
                val server = plugin.server
                val admission =
                    CreativeAdmission(
                        creativeAdmissionEnabled = { settings.current.worlds.creativeAdmissionEnabled },
                        defaultGameMode = { server.readInitialPlayerMode() },
                        savedMode = SavedPlayerMode(server.levelDirectory, server.onlineMode),
                        logger = plugin.logger,
                    )
                listOf(admission)
            }
        }

        override fun stop() = group.close()
    }

// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.worldpolicy

import com.google.inject.Inject
import org.bukkit.event.HandlerList
import org.bukkit.plugin.java.JavaPlugin
import ru.h1karo.sharecontrol.core.access.ActionPermission
import ru.h1karo.sharecontrol.paper.access.PaperAccess
import ru.h1karo.sharecontrol.paper.bootstrap.CreativeAdmission
import ru.h1karo.sharecontrol.paper.bootstrap.SavedPlayerMode
import ru.h1karo.sharecontrol.paper.bootstrap.readInitialPlayerMode
import ru.h1karo.sharecontrol.paper.config.PluginSettings
import ru.h1karo.sharecontrol.runtime.LifecycleComponent

internal class WorldPolicyLifecycle
    @Inject
    constructor(
        private val plugin: JavaPlugin,
        private val settings: PluginSettings,
        private val access: PaperAccess,
        private val actions: Set<@JvmSuppressWildcards ActionPermission>,
    ) : LifecycleComponent {
        private var admission: CreativeAdmission? = null
        private val registeredActions = mutableListOf<ActionPermission>()

        @Suppress("TooGenericExceptionCaught")
        override fun start() {
            try {
                val server = plugin.server
                val listener =
                    CreativeAdmission(
                        creativeAdmissionEnabled = { settings.current.creativeAdmissionEnabled },
                        defaultGameMode = { server.readInitialPlayerMode() },
                        savedMode = SavedPlayerMode(server.levelDirectory, server.onlineMode),
                        logger = plugin.logger,
                    )

                for (action in actions) {
                    access.register(action)
                    registeredActions += action
                }

                admission = listener
                server.pluginManager.registerEvents(listener, plugin)
            } catch (failure: Throwable) {
                runCatching { stop() }.exceptionOrNull()?.let { cleanupFailure ->
                    if (cleanupFailure !== failure) {
                        failure.addSuppressed(cleanupFailure)
                    }
                }
                throw failure
            }
        }

        override fun stop() {
            try {
                admission?.let(HandlerList::unregisterAll)
            } finally {
                admission = null
                registeredActions.asReversed().forEach(access::unregister)
                registeredActions.clear()
            }
        }
    }

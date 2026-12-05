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
import ru.h1karo.sharecontrol.paper.config.WorldPolicyConfigException
import ru.h1karo.sharecontrol.paper.config.WorldPolicyConfigReader
import ru.h1karo.sharecontrol.paper.config.WorldPolicySnapshot
import ru.h1karo.sharecontrol.runtime.LifecycleComponent
import java.io.IOException
import java.nio.file.Files

internal class WorldPolicyLifecycle
    @Inject
    constructor(
        private val plugin: JavaPlugin,
        private val reader: WorldPolicyConfigReader,
        private val settings: WorldPolicySettings,
        private val access: PaperAccess,
        private val actions: Set<@JvmSuppressWildcards ActionPermission>,
    ) : LifecycleComponent {
        private var admission: CreativeAdmission? = null

        @Suppress("TooGenericExceptionCaught")
        override fun start() {
            try {
                val snapshot = loadInitialSettings()
                val server = plugin.server
                val listener =
                    CreativeAdmission(
                        creativeAdmissionEnabled = { settings.current.creativeAdmissionEnabled },
                        defaultGameMode = { server.readInitialPlayerMode() },
                        savedMode = SavedPlayerMode(server.levelDirectory, server.onlineMode),
                        logger = plugin.logger,
                    )

                settings.current = snapshot
                actions.forEach(access::register)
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
                access.close()
            }
        }

        private fun loadInitialSettings(): WorldPolicySnapshot =
            try {
                plugin.saveDefaultConfig()
                reader.read(Files.readString(plugin.dataFolder.resolve("config.yml").toPath()))
            } catch (failure: WorldPolicyConfigException) {
                recoverSettings(failure)
            } catch (failure: IOException) {
                recoverSettings(failure)
            }

        private fun recoverSettings(failure: Exception): WorldPolicySnapshot {
            val details = failure.message ?: failure.javaClass.simpleName
            plugin.logger.severe(
                "Cannot load config.yml ($details). " +
                    "Creative admission is suspended in every world. Fix config.yml and restart.",
            )
            return WorldPolicySnapshot.recovery()
        }
    }

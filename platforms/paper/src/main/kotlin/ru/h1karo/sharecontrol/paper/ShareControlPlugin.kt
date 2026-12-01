// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper

import org.bukkit.plugin.java.JavaPlugin
import ru.h1karo.sharecontrol.paper.access.BukkitPermissionRegistrar
import ru.h1karo.sharecontrol.paper.access.PaperAccess
import ru.h1karo.sharecontrol.paper.access.PermissionProvider
import ru.h1karo.sharecontrol.paper.bootstrap.CreativeAdmission
import ru.h1karo.sharecontrol.paper.bootstrap.SavedPlayerMode
import ru.h1karo.sharecontrol.paper.bootstrap.readInitialPlayerMode
import ru.h1karo.sharecontrol.paper.config.WorldPolicyConfigException
import ru.h1karo.sharecontrol.paper.config.WorldPolicyConfigReader
import ru.h1karo.sharecontrol.paper.config.WorldPolicySnapshot
import java.io.IOException
import java.nio.file.Files

class ShareControlPlugin : JavaPlugin() {
    internal lateinit var activeSettings: WorldPolicySnapshot
        private set

    internal lateinit var access: PaperAccess
        private set

    override fun onEnable() {
        activeSettings = loadInitialSettings(WorldPolicyConfigReader())
        access =
            PaperAccess(
                PermissionProvider { sender, node -> sender.hasPermission(node) },
                BukkitPermissionRegistrar(server.pluginManager),
            )
        registerCreativeAdmission()
    }

    override fun onDisable() {
        if (::access.isInitialized) {
            access.close()
        }
    }

    private fun registerCreativeAdmission() {
        val admission =
            CreativeAdmission(
                creativeAdmissionEnabled = { activeSettings.creativeAdmissionEnabled },
                defaultGameMode = { server.readInitialPlayerMode() },
                savedMode = SavedPlayerMode(server.levelDirectory, server.onlineMode),
                logger = logger,
            )
        server.pluginManager.registerEvents(admission, this)
    }

    private fun loadInitialSettings(reader: WorldPolicyConfigReader): WorldPolicySnapshot =
        try {
            saveDefaultConfig()
            reader.read(Files.readString(dataFolder.resolve("config.yml").toPath()))
        } catch (failure: WorldPolicyConfigException) {
            recoverSettings(failure)
        } catch (failure: IOException) {
            recoverSettings(failure)
        }

    private fun recoverSettings(failure: Exception): WorldPolicySnapshot {
        val details = failure.message ?: failure.javaClass.simpleName
        logger.severe(
            "Cannot load config.yml ($details). " +
                "Creative admission is suspended in every world. Fix config.yml and restart.",
        )
        return WorldPolicySnapshot.recovery()
    }
}

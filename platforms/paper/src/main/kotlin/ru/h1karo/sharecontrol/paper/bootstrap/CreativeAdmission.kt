// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.bootstrap

import io.papermc.paper.connection.PlayerConfigurationConnection
import io.papermc.paper.event.connection.PlayerConnectionValidateLoginEvent
import io.papermc.paper.event.connection.configuration.AsyncPlayerConnectionConfigureEvent
import net.kyori.adventure.text.Component
import org.bukkit.GameMode
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerGameModeChangeEvent
import java.io.IOException
import java.util.Collections
import java.util.WeakHashMap
import java.util.logging.Level
import java.util.logging.Logger

internal class CreativeAdmission(
    private val creativeAdmissionEnabled: () -> Boolean,
    private val defaultGameMode: () -> GameMode,
    private val savedMode: SavedPlayerMode,
    private val logger: Logger,
) : Listener {
    private val suspended =
        Component.text("ShareControl has suspended Creative. Ask the administrator to fix config.yml and restart.")

    // The configuration task runs asynchronously. An abandoned connection can be collected without a login event.
    private val checkedSaves =
        Collections.synchronizedMap(WeakHashMap<PlayerConfigurationConnection, CheckedSave>())

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onGameModeChange(event: PlayerGameModeChangeEvent) {
        if (creativeAdmissionEnabled()) {
            return
        }

        if (event.newGameMode == GameMode.CREATIVE) {
            event.isCancelled = true
            event.cancelMessage(suspended)
        }
    }

    @EventHandler
    fun onConfigure(event: AsyncPlayerConnectionConfigureEvent) {
        if (creativeAdmissionEnabled()) {
            return
        }

        val connection = event.connection
        val saved = checkSavedMode(connection)
        if (saved == null) {
            // Closing the configuration connection precedes player loading and has no PlayerKickEvent.
            connection.disconnect(suspended)
        } else {
            checkedSaves[connection] = saved
        }
    }

    private fun checkSavedMode(connection: PlayerConfigurationConnection): CheckedSave? {
        val profile = connection.profile
        val id = profile.id
        val name = profile.name

        if (id == null || name == null) {
            return null
        }

        return try {
            val saved = savedMode.read(id, name)
            when {
                saved == null -> CheckedSave.NEW_PLAYER
                saved.mode == GameMode.CREATIVE -> null
                saved.isOfflineFallback -> CheckedSave.OFFLINE_FALLBACK
                else -> CheckedSave.NON_CREATIVE
            }
        } catch (failure: IOException) {
            logger.log(Level.WARNING, "Cannot verify the saved mode for $id during recovery.", failure)
            null
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    fun onValidateLogin(event: PlayerConnectionValidateLoginEvent) {
        if (creativeAdmissionEnabled()) {
            return
        }

        val connection = event.connection as? PlayerConfigurationConnection ?: return

        val saved =
            when (val checked = checkedSaves.remove(connection)) {
                // Paper may move the fallback while preparing spawn. Check what it will load next.
                CheckedSave.OFFLINE_FALLBACK -> checkSavedMode(connection).takeUnless { it == CheckedSave.NEW_PLAYER }

                else -> checked
            }

        // A new player can start in the server default without a game mode change event.
        val rejectsAdmission = saved == null || (saved == CheckedSave.NEW_PLAYER && !admitsNewPlayer())
        if (rejectsAdmission) {
            val reason = event.kickMessage ?: suspended
            event.kickMessage(reason)

            // Paper 26.3 can apply a legacy PlayerLoginEvent result after this event.
            connection.disconnect(reason)
        }
    }

    private fun admitsNewPlayer(): Boolean =
        try {
            defaultGameMode() != GameMode.CREATIVE
        } catch (failure: IOException) {
            logger.log(Level.WARNING, "Cannot verify the initial game mode during recovery.", failure)
            false
        }

    private enum class CheckedSave {
        NEW_PLAYER,
        NON_CREATIVE,
        OFFLINE_FALLBACK,
    }
}

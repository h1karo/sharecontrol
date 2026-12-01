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
import org.bukkit.event.player.AsyncPlayerPreLoginEvent
import org.bukkit.event.player.PlayerGameModeChangeEvent
import java.io.IOException
import java.util.Collections
import java.util.UUID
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

    @EventHandler(priority = EventPriority.HIGHEST)
    fun onPreLogin(event: AsyncPlayerPreLoginEvent) {
        if (creativeAdmissionEnabled()) {
            return
        }

        val profile = event.playerProfile
        if (checkSavedMode(profile.id, profile.name) == null) {
            if (event.loginResult == AsyncPlayerPreLoginEvent.Result.ALLOWED) {
                event.disallow(AsyncPlayerPreLoginEvent.Result.KICK_OTHER, suspended)
            }

            // Close before spawn preparation can move an offline UUID save. A legacy listener can override the result.
            event.connection.disconnect(event.kickMessage())
        }
    }

    @EventHandler
    fun onConfigure(event: AsyncPlayerConnectionConfigureEvent) {
        if (creativeAdmissionEnabled()) {
            return
        }

        val connection = event.connection
        val profile = connection.profile
        val saved = checkSavedMode(profile.id, profile.name)
        if (saved == null) {
            connection.disconnect(suspended)
        } else {
            checkedSaves[connection] = saved
        }
    }

    private fun checkSavedMode(
        id: UUID?,
        name: String?,
    ): CheckedSave? {
        if (id == null || name == null) {
            return null
        }

        return try {
            val saved = savedMode.read(id, name)
            if (saved?.isOfflineFallback == true) {
                // Spawn preparation can rename the fallback before the final admission check.
                logger.warning("Deferring login for $id during recovery to preserve its offline UUID save.")
            }

            when {
                saved == null -> CheckedSave.NEW_PLAYER
                saved.mode == GameMode.CREATIVE || saved.isOfflineFallback -> null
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

        val saved = checkedSaves.remove(connection)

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
    }
}

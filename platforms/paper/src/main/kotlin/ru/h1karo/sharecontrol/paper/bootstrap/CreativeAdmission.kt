package ru.h1karo.sharecontrol.paper.bootstrap

import net.kyori.adventure.text.Component
import org.bukkit.GameMode
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerGameModeChangeEvent
import org.bukkit.event.player.PlayerJoinEvent
import org.bukkit.event.player.PlayerKickEvent

internal class CreativeAdmission(
    private val creativeAdmissionEnabled: () -> Boolean,
) : Listener {
    private val suspended =
        Component.text("ShareControl has suspended Creative. Ask the administrator to fix config.yml and restart.")
    private var recoveryKick: Player? = null

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onGameModeChange(event: PlayerGameModeChangeEvent) {
        if (creativeAdmissionEnabled()) return

        // Paper can apply a forced default before the saved game mode is visible to plugins.
        // Leave that saved mode intact so the join guard can evaluate it.
        val selectsForcedLoginMode =
            event.cause == PlayerGameModeChangeEvent.Cause.DEFAULT_GAMEMODE && !event.player.isOnline
        if (selectsForcedLoginMode ||
            event.newGameMode == GameMode.CREATIVE ||
            event.player.gameMode == GameMode.CREATIVE
        ) {
            event.isCancelled = true
            event.cancelMessage(suspended)
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    fun onJoin(event: PlayerJoinEvent) {
        if (creativeAdmissionEnabled() || event.player.gameMode != GameMode.CREATIVE) return

        // The saved mode and inventory are loaded. Disconnect on the server thread
        // before Paper finishes joining and starts processing gameplay.
        event.joinMessage(null)
        recoveryKick = event.player
        try {
            event.player.kick(suspended, PlayerKickEvent.Cause.PLUGIN)
        } finally {
            recoveryKick = null
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    fun onKick(event: PlayerKickEvent) {
        // A cancelled recovery kick would admit the loaded Creative inventory.
        if (event.player === recoveryKick && event.cause == PlayerKickEvent.Cause.PLUGIN) {
            event.isCancelled = false
            event.leaveMessage(null)
        }
    }
}

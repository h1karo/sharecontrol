// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.profiles

import org.bukkit.GameMode
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerChangedWorldEvent
import org.bukkit.event.player.PlayerGameModeChangeEvent
import org.bukkit.event.player.PlayerJoinEvent
import org.bukkit.event.player.PlayerQuitEvent
import ru.h1karo.sharecontrol.core.context.WorldId
import ru.h1karo.sharecontrol.core.profiles.ModeAdmission
import ru.h1karo.sharecontrol.core.profiles.ProfilePermissions
import ru.h1karo.sharecontrol.core.profiles.TransitionOutcome
import ru.h1karo.sharecontrol.messages.Message
import ru.h1karo.sharecontrol.messages.MessageService
import ru.h1karo.sharecontrol.paper.access.PaperAccess
import ru.h1karo.sharecontrol.paper.delivery.deliverMessage
import ru.h1karo.sharecontrol.paper.worldpolicy.WorldPolicySettings
import java.util.UUID
import java.util.WeakHashMap
import java.util.logging.Logger

internal class ProfileModeListener(
    private val profiles: ProfileCoordinator,
    private val settings: WorldPolicySettings,
    private val access: PaperAccess,
    private val messages: MessageService,
    private val logger: Logger,
    private val nextTick: (Player, () -> Unit) -> Unit,
) : Listener {
    private val forcedSurvival = mutableSetOf<UUID>()
    private val decisions = WeakHashMap<PlayerGameModeChangeEvent, TransitionOutcome>()

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onModeChange(event: PlayerGameModeChangeEvent) {
        decisions[event] = evaluate(event)
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun onModeChangeComplete(event: PlayerGameModeChangeEvent) {
        val decision =
            decisions.remove(event)
                ?: if (!event.isCancelled) evaluate(event) else return

        if (decision == TransitionOutcome.STARTED) {
            val world = event.player.world
            if (event.newGameMode == GameMode.CREATIVE && !settings.current.admitsCreative(world.name)) {
                event.isCancelled = true
            }

            // Paper commits the mode after the event returns. A late cancellation leaves the old mode live.
            finishNextTick(event.player, event.newGameMode)
        } else if (decision != TransitionOutcome.ALLOWED) {
            event.isCancelled = true
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    fun onJoin(event: PlayerJoinEvent) {
        val player = event.player
        profiles.join(player)
        if (profiles.state(player.uniqueId).pendingOrQuarantined) {
            notify(player, ProfileMessages.unavailable())
        } else {
            enforceWorld(player)
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun onQuit(event: PlayerQuitEvent) {
        profiles.quit(event.player)
    }

    @EventHandler(priority = EventPriority.LOWEST)
    fun onChangedWorld(event: PlayerChangedWorldEvent) {
        enforceWorld(event.player)
    }

    private fun evaluate(event: PlayerGameModeChangeEvent): TransitionOutcome {
        val player = event.player
        // Paper can apply its forced mode while loading player data, before PlayerJoinEvent.
        val appliesInitialMode = event.cause == PlayerGameModeChangeEvent.Cause.DEFAULT_GAMEMODE && !player.isOnline
        val requested = event.newGameMode.profileMode()
        val pluginRequest = event.cause == PlayerGameModeChangeEvent.Cause.PLUGIN
        val quarantineRequest = pluginRequest && profiles.isQuarantineRequest(player, requested)
        if (appliesInitialMode || quarantineRequest) {
            return TransitionOutcome.ALLOWED
        }

        val world = player.world
        val creativeAllowed = settings.current.admitsCreative(world.name)
        val survivalRequest = pluginRequest && event.newGameMode == GameMode.SURVIVAL
        val forceSurvival = survivalRequest && forcedSurvival.remove(player.uniqueId)
        val admission =
            ModeAdmission(
                world = WorldId(world.uid),
                requested = requested,
                permission = access.check(player, ProfilePermissions.forMode(requested)),
                creativeAllowed = creativeAllowed,
                forceSurvival = forceSurvival,
            )
        val decision = profiles.prepare(player, admission)
        if (decision != TransitionOutcome.ALLOWED && decision != TransitionOutcome.STARTED) {
            event.isCancelled = true
            notify(player, ProfileMessages.modeDenied(decision))
        }

        return decision
    }

    private fun finishNextTick(
        player: Player,
        requested: GameMode,
    ) {
        nextTick(player) {
            profiles.finish(player)
            if (requested == GameMode.CREATIVE) {
                enforceWorld(player)
            }
        }
    }

    internal fun enforceWorld(player: Player) {
        if (!settings.restrictsCreative(player) || profiles.state(player.uniqueId).pendingOrQuarantined) {
            return
        }

        val id = player.uniqueId
        forcedSurvival += id
        try {
            player.gameMode = GameMode.SURVIVAL
        } finally {
            forcedSurvival.remove(id)
        }

        if (settings.restrictsCreative(player)) {
            notify(player, ProfileMessages.worldRestricted())
        }
    }

    private fun notify(
        player: Player,
        message: Message,
    ) {
        deliverMessage(messages.render(message, player.locale()), player, logger)
    }
}

internal fun WorldPolicySettings.restrictsCreative(player: Player): Boolean =
    player.gameMode == GameMode.CREATIVE && !current.admitsCreative(player.world.name)

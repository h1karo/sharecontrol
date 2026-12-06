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
    private val forcedSurvival = mutableSetOf<Player>()
    private val decisions = WeakHashMap<PlayerGameModeChangeEvent, ModeDecision>()

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onModeChange(event: PlayerGameModeChangeEvent) {
        decisions[event] = evaluate(event)
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun onModeChangeComplete(event: PlayerGameModeChangeEvent) {
        val decision =
            decisions.remove(event)
                ?: if (!event.isCancelled) evaluate(event) else return

        if (decision.outcome == TransitionOutcome.STARTED) {
            val world = event.player.world
            if (event.newGameMode == GameMode.CREATIVE && !settings.current.admitsCreative(world.name)) {
                event.isCancelled = true
            }

            // Paper commits the mode after the event returns. A late cancellation leaves the old mode live.
            finishNextTick(event.player, decision)
        } else if (decision.outcome != TransitionOutcome.ALLOWED) {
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

    private fun evaluate(event: PlayerGameModeChangeEvent): ModeDecision {
        val player = event.player
        // Paper can apply its forced mode while loading player data, before PlayerJoinEvent.
        val appliesInitialMode = event.cause == PlayerGameModeChangeEvent.Cause.DEFAULT_GAMEMODE && !player.isOnline
        val requested = event.newGameMode.profileMode()
        val pluginRequest = event.cause == PlayerGameModeChangeEvent.Cause.PLUGIN
        val quarantineRequest = pluginRequest && profiles.isQuarantineRequest(player, requested)
        if (appliesInitialMode || quarantineRequest) {
            return ModeDecision(TransitionOutcome.ALLOWED)
        }

        val world = player.world
        val creativeAllowed = settings.current.admitsCreative(world.name)
        val survivalRequest = pluginRequest && event.newGameMode == GameMode.SURVIVAL
        val forceSurvival = survivalRequest && forcedSurvival.remove(player)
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

        return ModeDecision(decision, policyFallback = forceSurvival)
    }

    private fun finishNextTick(
        player: Player,
        decision: ModeDecision,
    ) {
        nextTick(player) {
            profiles.finish(player)
            // A world change can occur while any mode request is pending. A veto of the fallback stops here.
            if (!decision.policyFallback) {
                enforceWorld(player)
            }
        }
    }

    internal fun enforceWorld(player: Player) {
        if (!settings.restrictsCreative(player) || profiles.state(player.uniqueId).pendingOrQuarantined) {
            return
        }

        forcedSurvival += player
        try {
            player.gameMode = GameMode.SURVIVAL
        } finally {
            forcedSurvival.remove(player)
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

    private data class ModeDecision(
        val outcome: TransitionOutcome,
        val policyFallback: Boolean = false,
    )
}

internal fun WorldPolicySettings.restrictsCreative(player: Player): Boolean =
    player.gameMode == GameMode.CREATIVE && !current.admitsCreative(player.world.name)

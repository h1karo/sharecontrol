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
import ru.h1karo.sharecontrol.core.access.ActionAccessResult
import ru.h1karo.sharecontrol.core.context.WorldId
import ru.h1karo.sharecontrol.core.profiles.ModeAdmission
import ru.h1karo.sharecontrol.core.profiles.ProfilePermissions
import ru.h1karo.sharecontrol.core.profiles.TransitionOutcome
import ru.h1karo.sharecontrol.messages.Message
import ru.h1karo.sharecontrol.messages.MessageService
import ru.h1karo.sharecontrol.paper.access.PaperAccess
import ru.h1karo.sharecontrol.paper.config.PluginSettings
import ru.h1karo.sharecontrol.paper.context.playerMode
import ru.h1karo.sharecontrol.paper.delivery.component
import ru.h1karo.sharecontrol.paper.delivery.deliverMessage
import ru.h1karo.sharecontrol.paper.delivery.messageLocale
import java.util.WeakHashMap
import java.util.logging.Logger

@Suppress("LongParameterList")
internal class ProfileModeListener(
    private val profiles: ProfileCoordinator,
    private val settings: PluginSettings,
    private val access: PaperAccess,
    private val messages: MessageService,
    private val logger: Logger,
    private val inventoryUses: ProfileInventoryUses,
    private val nextTick: (Player, () -> Unit) -> Unit,
) : Listener {
    private val admission = LoginAdmission(profiles, access, messages)
    private val forcedSurvival = mutableSetOf<Player>()
    private val awaitingAdmission = mutableSetOf<Player>()
    private val deferredLoginModes = WeakHashMap<Player, GameMode>()
    private val loginModeRequests = mutableMapOf<Player, GameMode>()
    private val decisions = WeakHashMap<PlayerGameModeChangeEvent, ModeDecision>()

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onModeChange(event: PlayerGameModeChangeEvent) {
        if (!event.isInitialModeAssignment()) {
            decisions[event] = evaluate(event)
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun onModeChangeComplete(event: PlayerGameModeChangeEvent) {
        if (event.isInitialModeAssignment()) {
            if (!event.isCancelled) {
                // Paper restores the saved mode when this event is cancelled. Its PDC is read later.
                deferredLoginModes[event.player] = event.newGameMode
                event.isCancelled = true
            }

            return
        }

        val decision =
            decisions.remove(event)
                ?: if (!event.isCancelled) evaluate(event) else return

        if (decision.outcome == TransitionOutcome.STARTED) {
            val world = event.player.world
            if (event.newGameMode == GameMode.CREATIVE && !settings.current.worlds.admitsCreative(world.name)) {
                event.isCancelled = true
            }

            // Paper commits the mode after the event returns. A late cancellation leaves the old mode live.
            if (!decision.loginAssignment) {
                finishNextTick(event.player, decision)
            }
        } else if (decision.outcome != TransitionOutcome.ALLOWED) {
            event.isCancelled = true
        }
    }

    // Until join handlers finish installing permissions, the missing session keeps profile actions blocked.
    @EventHandler(priority = EventPriority.MONITOR)
    fun onJoin(event: PlayerJoinEvent) {
        val player = event.player
        if (!player.isOnline) {
            return
        }

        awaitingAdmission += player
        profiles.join(player)
        if (!player.isDead) {
            onRespawnReady(player)
        }
    }

    internal fun onRespawnReady(player: Player) {
        val loginMode = deferredLoginModes.remove(player)
        if (admission.finishRefusal(player)) {
            return
        }

        if (profiles.state(player.uniqueId).pendingOrQuarantined) {
            notify(player, ProfileMessages.unavailable())
            return
        }

        if (loginMode != null && loginMode != player.gameMode) {
            applyLoginMode(player, loginMode)
        }

        if (!player.isDead) {
            val joining = player in awaitingAdmission
            if (joining) {
                admission.check(player, ::applyLoginMode)
            }

            enforceWorld(player, joining)
            awaitingAdmission.remove(player)
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun onQuit(event: PlayerQuitEvent) {
        admission.quit(event.player)
        awaitingAdmission.remove(event.player)
        deferredLoginModes.remove(event.player)
        profiles.quit(event.player)
    }

    @EventHandler(priority = EventPriority.LOWEST)
    fun onChangedWorld(event: PlayerChangedWorldEvent) {
        // A nested world change must not bypass the personal admission still being decided.
        if (event.player !in awaitingAdmission) {
            enforceWorld(event.player)
        }
    }

    private fun evaluate(event: PlayerGameModeChangeEvent): ModeDecision {
        val player = event.player
        val requested = event.newGameMode.playerMode()
        val pluginRequest = event.cause == PlayerGameModeChangeEvent.Cause.PLUGIN
        val quarantineRequest = pluginRequest && profiles.isQuarantineRequest(player, requested)
        if (quarantineRequest) {
            return ModeDecision(TransitionOutcome.ALLOWED)
        }

        val loginAssignment = pluginRequest && loginModeRequests.remove(player, event.newGameMode)
        val world = player.world
        val creativeAllowed = settings.current.worlds.admitsCreative(world.name)
        val survivalRequest = pluginRequest && event.newGameMode == GameMode.SURVIVAL
        val forceSurvival = survivalRequest && forcedSurvival.remove(player)
        val admission =
            ModeAdmission(
                world = WorldId(world.uid),
                requested = requested,
                permission = access.checkAndReportFailure(player, ProfilePermissions.forMode(requested)),
                creativeAllowed = creativeAllowed,
                forceSurvival = forceSurvival,
            )
        val switching = player.gameMode != event.newGameMode
        val decision =
            if (switching && inventoryUses.recordSwitchConflictIfReserved(player)) {
                TransitionOutcome.PENDING
            } else {
                profiles.prepare(player, admission)
            }
        if (decision != TransitionOutcome.ALLOWED && decision != TransitionOutcome.STARTED) {
            event.isCancelled = true
            notify(player, ProfileMessages.modeDenied(decision))
        }

        return ModeDecision(decision, policyFallback = forceSurvival, loginAssignment = loginAssignment)
    }

    private fun applyLoginMode(
        player: Player,
        mode: GameMode,
    ): Boolean {
        loginModeRequests[player] = mode
        try {
            player.gameMode = mode
        } finally {
            loginModeRequests.remove(player)
        }

        // Reconciliation can switch to quarantine Spectator after a veto.
        val applied = player.gameMode == mode
        // Respawn restores protected effects before reconciliation clears them for the target.
        if (!player.isDead) {
            profiles.finish(player)
        }

        return applied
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

    internal fun enforceWorld(
        player: Player,
        joining: Boolean = false,
    ) {
        val restricted = settings.restrictsCreative(player) && !player.isDead
        if (!restricted || profiles.state(player.uniqueId).pendingOrQuarantined) {
            return
        }

        if (player in inventoryUses) {
            nextTick(player) { enforceWorld(player, joining) }
            return
        }

        player.clearActiveItem()

        forcedSurvival += player
        try {
            if (joining) {
                applyLoginMode(player, GameMode.SURVIVAL)
            } else {
                player.gameMode = GameMode.SURVIVAL
            }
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
        deliverMessage(messages.resolve(message, player.messageLocale()), player, logger)
    }

    private data class ModeDecision(
        val outcome: TransitionOutcome,
        val policyFallback: Boolean = false,
        val loginAssignment: Boolean = false,
    )
}

private class LoginAdmission(
    private val profiles: ProfileCoordinator,
    private val access: PaperAccess,
    private val messages: MessageService,
) {
    private val refused = mutableSetOf<Player>()

    fun quit(player: Player) {
        refused.remove(player)
    }

    fun finishRefusal(player: Player): Boolean {
        val pending = refused.remove(player)
        if (pending) {
            refuse(player)
        }

        return pending
    }

    fun check(
        player: Player,
        applyLoginMode: (Player, GameMode) -> Boolean,
    ) {
        val current = player.gameMode
        val unavailable = player.isDead || profiles.state(player.uniqueId).pendingOrQuarantined
        if (unavailable) {
            return
        }

        val admission = checkMode(player, current)
        if (admission == ActionAccessResult.Allowed) {
            return
        }

        val fallback = selectFallback(player, current)
        if (fallback == null || !applyLoginMode(player, fallback)) {
            refuse(player)
        }
    }

    private fun selectFallback(
        player: Player,
        current: GameMode,
    ): GameMode? {
        for (mode in loginFallbacks) {
            if (mode == current) {
                continue
            }

            val result = checkMode(player, mode)
            if (result == ActionAccessResult.Allowed) {
                return mode
            }
        }

        return null
    }

    private fun refuse(player: Player) {
        if (player.isDead) {
            // Complete the protected respawn and journal before disconnecting a vetoed login.
            refused.add(player)
            return
        }

        profiles.denyAdmission(player)
        val denial = ProfileMessages.modeDenied(TransitionOutcome.DENIED)
        player.kick(messages.resolve(denial, player.messageLocale()).component())
    }

    private fun checkMode(
        player: Player,
        mode: GameMode,
    ): ActionAccessResult = access.checkAndReportFailure(player, ProfilePermissions.forMode(mode.playerMode()))
}

private val loginFallbacks = listOf(GameMode.SURVIVAL, GameMode.ADVENTURE, GameMode.SPECTATOR)

private fun PlayerGameModeChangeEvent.isInitialModeAssignment(): Boolean =
    cause == PlayerGameModeChangeEvent.Cause.DEFAULT_GAMEMODE && !player.isOnline

internal fun PluginSettings.restrictsCreative(player: Player): Boolean =
    player.gameMode == GameMode.CREATIVE && !current.worlds.admitsCreative(player.world.name)

// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.profiles.admission

import org.bukkit.GameMode
import org.bukkit.entity.Player
import ru.h1karo.sharecontrol.core.context.WorldId
import ru.h1karo.sharecontrol.core.profiles.ModeAdmission
import ru.h1karo.sharecontrol.core.profiles.ProfilePermissions
import ru.h1karo.sharecontrol.paper.access.PaperAccess
import ru.h1karo.sharecontrol.paper.config.PluginSettings
import ru.h1karo.sharecontrol.paper.context.playerMode
import ru.h1karo.sharecontrol.paper.event.profiles.access.ProfileInventoryUses
import ru.h1karo.sharecontrol.paper.event.profiles.transition.ProfileCoordinator
import ru.h1karo.sharecontrol.paper.event.profiles.transition.ProfileCoordinator.TransitionOutcome
import ru.h1karo.sharecontrol.paper.event.profiles.transition.ProfileSession
import java.util.Collections
import java.util.IdentityHashMap

/** One-shot markers are scoped to the synchronous game mode setter, including nested callbacks. */
internal class ModeRequests(
    private val profiles: ProfileCoordinator,
    private val settings: PluginSettings,
    private val access: PaperAccess,
    private val inventoryUses: ProfileInventoryUses,
) {
    private val forcedSurvival = Collections.newSetFromMap(IdentityHashMap<Player, Boolean>())
    private val loginModeRequests = IdentityHashMap<Player, GameMode>()

    fun prepareModeChange(
        player: Player,
        mode: GameMode,
        pluginRequest: Boolean,
    ): Decision {
        val requested = mode.playerMode()
        val quarantine = pluginRequest && profiles.consumeQuarantineRequest(player, requested)
        if (quarantine) {
            return Decision(TransitionOutcome.Allowed, Origin.Quarantine)
        }

        val login = pluginRequest && loginModeRequests.remove(player, mode)
        val world = player.world
        val creativeAllowed = settings.current.worlds.admitsCreative(world.name)
        val forced = pluginRequest && mode == GameMode.SURVIVAL && forcedSurvival.remove(player)
        val origin = Origin.Request(login = login, forcedSurvival = forced)
        val request =
            ModeAdmission(
                world = WorldId(world.uid),
                requested = requested,
                permission = access.checkAndReportFailure(player, ProfilePermissions.forMode(requested)),
                creativeAllowed = creativeAllowed,
                forceSurvival = origin.forcedSurvival,
            )
        val outcome = prepare(player, mode, request)
        return Decision(outcome, origin)
    }

    private fun prepare(
        player: Player,
        mode: GameMode,
        request: ModeAdmission,
    ): TransitionOutcome {
        val switching = player.gameMode != mode
        if (switching && inventoryUses.recordSwitchConflictIfReserved(player)) {
            return TransitionOutcome.Refusal.PENDING
        }

        return profiles.prepare(player, request)
    }

    /** Return the mode observed immediately after dispatch, before reconciliation can enter quarantine. */
    fun requestLoginMode(
        player: Player,
        mode: GameMode,
    ): LoginResult {
        loginModeRequests[player] = mode
        try {
            player.gameMode = mode
        } finally {
            loginModeRequests.remove(player)
        }

        // Reconciliation can switch to quarantine Spectator after a veto.
        val result = if (player.gameMode == mode) LoginResult.APPLIED else LoginResult.NOT_APPLIED
        // Respawn restores protected effects before reconciliation clears them for the target.
        if (!player.isDead) {
            profiles.finish(player)
        }

        return result
    }

    fun requestSurvival(
        player: Player,
        joining: Boolean,
    ) {
        player.clearActiveItem()
        forcedSurvival += player
        try {
            if (joining) {
                requestLoginMode(player, GameMode.SURVIVAL)
            } else {
                player.gameMode = GameMode.SURVIVAL
            }
        } finally {
            forcedSurvival.remove(player)
        }
    }

    sealed interface Origin {
        data object Quarantine : Origin

        class Request(
            val login: Boolean,
            val forcedSurvival: Boolean,
        ) : Origin
    }

    class Decision(
        val outcome: TransitionOutcome,
        val origin: Origin,
    ) {
        val completion =
            when {
                outcome !is TransitionOutcome.Started || origin !is Origin.Request -> Completion.None
                origin.login -> Completion.AfterDispatch
                else -> Completion.NextTick(outcome.attempt, recheckWorld = !origin.forcedSurvival)
            }
    }

    sealed interface Completion {
        data object None : Completion

        data object AfterDispatch : Completion

        class NextTick(
            val attempt: ProfileSession.Attempt,
            val recheckWorld: Boolean,
        ) : Completion
    }

    enum class LoginResult {
        APPLIED,
        NOT_APPLIED,
    }
}

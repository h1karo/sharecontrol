// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.profiles.admission

import org.bukkit.GameMode
import org.bukkit.entity.Player
import org.bukkit.event.player.PlayerGameModeChangeEvent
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
import ru.h1karo.sharecontrol.paper.event.profiles.transition.ProfileSession.Membership.WorldVisit
import java.util.IdentityHashMap

/** One-shot markers are scoped to the synchronous game mode setter, including nested callbacks. */
internal class ModeRequests(
    private val profiles: ProfileCoordinator,
    private val settings: PluginSettings,
    private val access: PaperAccess,
    private val inventoryUses: ProfileInventoryUses,
) {
    private val setters = IdentityHashMap<Player, Setter>()

    /** Observe even cancelled events. A later listener may reopen this very event. */
    fun observeModeChange(event: PlayerGameModeChangeEvent) {
        if (event.cause == PlayerGameModeChangeEvent.Cause.PLUGIN) {
            setters[event.player]?.bindFirstEvent(event)
        }
    }

    fun prepareModeChange(event: PlayerGameModeChangeEvent): Decision {
        val player = event.player
        val mode = event.newGameMode
        val pluginRequest = event.cause == PlayerGameModeChangeEvent.Cause.PLUGIN
        val requested = mode.playerMode()
        val quarantine = pluginRequest && profiles.consumeQuarantineRequest(player, requested)
        if (quarantine) {
            return Decision(TransitionOutcome.Allowed, Origin.Quarantine)
        }

        val setter = setters[player]
        val origin = setter?.findOrigin(event) ?: Origin.Request()
        val world = player.world
        val creativeAllowed = settings.current.worlds.admitsCreative(world.name)
        val request =
            ModeAdmission(
                world = WorldId(world.uid),
                requested = requested,
                permission = access.checkAndReportFailure(player, ProfilePermissions.forMode(requested)),
                creativeAllowed = creativeAllowed,
                forceSurvival = origin.forcedSurvival,
            )
        val outcome = prepare(player, mode, request)
        return Decision(outcome, origin, setter?.findFallbackVisit(event))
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
    ): LoginResult = dispatchLogin(player, mode, forcedSurvival = false)

    private fun dispatchLogin(
        player: Player,
        mode: GameMode,
        forcedSurvival: Boolean,
    ): LoginResult {
        val login = LoginRequest()
        dispatch(player, mode, Origin.Request(login, forcedSurvival))

        // Reconciliation can switch to quarantine Spectator after a veto.
        val result = if (player.gameMode == mode) LoginResult.APPLIED else LoginResult.NOT_APPLIED
        // Respawn restores protected effects before reconciliation clears them for the target.
        val attempt = login.attempt
        if (!player.isDead && attempt != null) {
            profiles.finish(player, attempt)
        }

        return result
    }

    fun requestSurvival(
        player: Player,
        joining: Boolean,
    ) {
        player.clearActiveItem()
        if (joining) {
            dispatchLogin(player, GameMode.SURVIVAL, forcedSurvival = true)
        } else {
            dispatch(player, GameMode.SURVIVAL, Origin.Request(forcedSurvival = true))
        }
    }

    private fun dispatch(
        player: Player,
        mode: GameMode,
        origin: Origin.Request,
    ) {
        val fallbackVisit = if (origin.forcedSurvival) profiles.findMembership(player)?.visit else null
        val previous = setters.put(player, Setter(mode, origin, fallbackVisit))
        try {
            player.gameMode = mode
        } finally {
            if (previous == null) {
                setters.remove(player)
            } else {
                setters[player] = previous
            }
        }
    }

    private class Setter(
        private val mode: GameMode,
        private val origin: Origin.Request,
        private val fallbackVisit: WorldVisit?,
    ) {
        private var bound: PlayerGameModeChangeEvent? = null

        fun bindFirstEvent(event: PlayerGameModeChangeEvent) {
            if (bound == null && event.newGameMode == mode) {
                bound = event
            }
        }

        fun findOrigin(event: PlayerGameModeChangeEvent): Origin.Request? = origin.takeIf { bound === event }

        // A second matching request needs personal permission but still belongs to this world check.
        fun findFallbackVisit(event: PlayerGameModeChangeEvent): WorldVisit? =
            fallbackVisit?.takeIf { event.cause == PlayerGameModeChangeEvent.Cause.PLUGIN && event.newGameMode == mode }
    }

    class LoginRequest {
        var attempt: ProfileSession.Attempt? = null
    }

    sealed interface Origin {
        data object Quarantine : Origin

        class Request(
            val login: LoginRequest? = null,
            val forcedSurvival: Boolean = false,
        ) : Origin
    }

    class Decision(
        val outcome: TransitionOutcome,
        origin: Origin,
        fallbackVisit: WorldVisit? = null,
    ) {
        val completion =
            when {
                outcome !is TransitionOutcome.Started || origin !is Origin.Request -> Completion.None
                origin.login != null -> Completion.AfterDispatch(origin.login, outcome.attempt)
                else -> Completion.NextTick(outcome.attempt, fallbackVisit)
            }
    }

    sealed interface Completion {
        data object None : Completion

        class AfterDispatch(
            private val login: LoginRequest,
            private val attempt: ProfileSession.Attempt,
        ) : Completion {
            fun bindToLogin() {
                login.attempt = attempt
            }
        }

        class NextTick(
            val attempt: ProfileSession.Attempt,
            val fallbackVisit: WorldVisit?,
        ) : Completion
    }

    enum class LoginResult {
        APPLIED,
        NOT_APPLIED,
    }
}

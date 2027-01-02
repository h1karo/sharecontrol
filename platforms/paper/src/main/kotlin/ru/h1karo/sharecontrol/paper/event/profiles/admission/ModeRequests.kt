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
import ru.h1karo.sharecontrol.paper.event.profiles.transition.ProfileMembership
import ru.h1karo.sharecontrol.paper.event.profiles.transition.WorldVisits.WorldVisit
import java.util.IdentityHashMap

/** One-shot markers are scoped to the synchronous game mode setter, including nested callbacks. */
internal class ModeRequests(
    private val profiles: ProfileCoordinator,
    private val settings: PluginSettings,
    private val access: PaperAccess,
    private val inventoryUses: ProfileInventoryUses,
) {
    private val setters = IdentityHashMap<Player, Setter>()

    var disabled = false
        private set

    fun cancelLoginsOnDisable() {
        disabled = true
        for ((player, current) in setters) {
            var setter: Setter? = current
            while (setter != null) {
                val membership = setter.cancelLogin()
                if (membership != null) {
                    profiles.detachLogin(player, membership)
                }

                setter = setter.previous
            }
        }
    }

    /** Observe even cancelled events. A later listener may reopen this very event. */
    fun observeModeChange(event: PlayerGameModeChangeEvent) {
        if (event.cause == PlayerGameModeChangeEvent.Cause.PLUGIN) {
            setters[event.player]?.bindFirstEvent(event)
        }
    }

    /** No listener decision survives a disable during preparation. */
    fun prepareModeChange(event: PlayerGameModeChangeEvent): Decision? {
        val player = event.player
        val mode = event.newGameMode
        val pluginRequest = event.cause == PlayerGameModeChangeEvent.Cause.PLUGIN
        val requested = mode.playerMode()
        val quarantine = pluginRequest && profiles.consumeQuarantineRequest(player, requested)
        if (quarantine) {
            return Decision.Evaluated(TransitionOutcome.Allowed, Origin.Quarantine)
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
        return prepare(event, request, origin, setter?.findFallbackVisit(event))
    }

    /** Only the first matching event uses the exception. A nested personal request shares settlement only. */
    fun worldExceptionExpired(
        player: Player,
        completion: Completion,
    ): Boolean {
        if (completion !is Completion.NextTick || !completion.forcedSurvival) {
            return false
        }

        val membership = profiles.findMembership(player)
        return membership?.visits?.current !== completion.attempt.fallbackVisit
    }

    private fun prepare(
        event: PlayerGameModeChangeEvent,
        request: ModeAdmission,
        origin: Origin.Request,
        fallbackVisit: WorldVisit?,
    ): Decision? {
        val player = event.player
        val visit =
            if (origin.login != null) {
                fallbackVisit
            } else {
                // A matching personal request shares settlement only after this visit issued a setter.
                val visits = fallbackVisit?.let { profiles.findMembership(player)?.visits }
                visits?.current?.takeIf { it.check?.requested == true }
            }
        if (origin.forcedSurvival && visit !== fallbackVisit) {
            // The setter lost its exception before preparation. The new visit owns its own decision.
            return Decision.Expired
        }

        val switching = player.gameMode != event.newGameMode
        val outcome =
            if (switching && inventoryUses.recordSwitchConflictIfReserved(player)) {
                TransitionOutcome.Refusal.PENDING
            } else {
                profiles.prepare(player, request, visit)
            }
        return if (disabled) null else Decision.Evaluated(outcome, origin)
    }

    /** Report whether dispatch applied the mode before reconciliation. A disabled login stops here. */
    fun requestLoginMode(
        player: Player,
        mode: GameMode,
    ): Boolean = dispatchLogin(player, mode, forcedSurvival = false)

    private fun dispatchLogin(
        player: Player,
        mode: GameMode,
        forcedSurvival: Boolean,
    ): Boolean {
        val membership = profiles.findMembership(player) ?: return false
        val login = LoginRequest(membership)
        dispatch(player, mode, Origin.Request(login, forcedSurvival))

        // The plugin loader may already be closed when Paper returns from the setter.
        return if (disabled) false else finishLogin(player, mode, login)
    }

    private fun finishLogin(
        player: Player,
        mode: GameMode,
        login: LoginRequest,
    ): Boolean {
        // Reconciliation can switch to quarantine Spectator after a veto.
        val applied = player.gameMode == mode
        // Respawn restores protected effects before reconciliation clears them for the target.
        val attempt = login.attempt
        if (!player.isDead && attempt != null) {
            profiles.finish(player, attempt)
        }

        return applied
    }

    fun requestSurvival(
        player: Player,
        joining: Boolean,
    ) {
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
        val fallbackVisit =
            if (origin.forcedSurvival) {
                val membership = origin.login?.membership ?: profiles.findMembership(player)
                val visit = membership?.visits?.current
                visit?.check?.recordRequest()
                visit
            } else {
                null
            }
        val previous = setters[player]
        setters[player] = Setter(mode, origin, fallbackVisit, previous)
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
        val previous: Setter?,
    ) {
        private var bound: PlayerGameModeChangeEvent? = null

        fun cancelLogin(): ProfileMembership? {
            val login = origin.login ?: return null
            bound?.isCancelled = true
            return login.membership
        }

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

    class LoginRequest(
        val membership: ProfileMembership,
    ) {
        var attempt: ProfileMembership.Attempt? = null
    }

    sealed interface Origin {
        data object Quarantine : Origin

        class Request(
            val login: LoginRequest? = null,
            val forcedSurvival: Boolean = false,
        ) : Origin
    }

    sealed interface Decision {
        val outcome: TransitionOutcome?
        val completion: Completion
        val cancelsEvent: Boolean
            get() = this is Expired || outcome is TransitionOutcome.Refusal

        data object Expired : Decision {
            override val outcome: TransitionOutcome? = null
            override val completion = Completion.None
        }

        class Evaluated(
            override val outcome: TransitionOutcome,
            origin: Origin,
        ) : Decision {
            override val completion =
                when {
                    outcome !is TransitionOutcome.Started || origin !is Origin.Request -> Completion.None
                    origin.login != null -> Completion.AfterDispatch(origin.login, outcome.attempt)
                    else -> Completion.NextTick(outcome.attempt, origin.forcedSurvival)
                }
        }
    }

    sealed interface Completion {
        data object None : Completion

        class AfterDispatch(
            private val login: LoginRequest,
            private val attempt: ProfileMembership.Attempt,
        ) : Completion {
            fun bindToLogin() {
                login.attempt = attempt
            }
        }

        class NextTick(
            val attempt: ProfileMembership.Attempt,
            val forcedSurvival: Boolean,
        ) : Completion {
            fun needsWorldCheck(claimed: ProfileMembership.Attempt?): Boolean {
                val visit = attempt.fallbackVisit
                if (claimed !== attempt) {
                    // A change of policy after an unrestricted respawn still matters to this attempt.
                    return visit == null && attempt.membership.canRecheck(attempt)
                }

                return visit !== attempt.membership.visits.current
            }
        }
    }
}

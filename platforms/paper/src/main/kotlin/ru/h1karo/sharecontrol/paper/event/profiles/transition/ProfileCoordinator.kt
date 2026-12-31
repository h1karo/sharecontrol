// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.profiles.transition

import org.bukkit.GameMode
import org.bukkit.entity.Player
import ru.h1karo.sharecontrol.core.profiles.ModeAdmission
import ru.h1karo.sharecontrol.core.profiles.PlayerProfiles
import ru.h1karo.sharecontrol.core.profiles.ProfileAccess
import ru.h1karo.sharecontrol.core.profiles.ProfileMode
import ru.h1karo.sharecontrol.core.profiles.ProfileRecord
import ru.h1karo.sharecontrol.core.profiles.ProfileRules
import ru.h1karo.sharecontrol.core.profiles.ProfileState
import ru.h1karo.sharecontrol.core.profiles.TransitionOutcome
import ru.h1karo.sharecontrol.paper.event.profiles.transition.ProfileSession.Status
import ru.h1karo.sharecontrol.paper.storage.profiles.hasProtectedProfileDeath
import ru.h1karo.sharecontrol.paper.storage.profiles.recoverInterruptedProfileRespawn
import java.util.Collections
import java.util.IdentityHashMap
import java.util.UUID
import java.util.logging.Logger

/** Owns each online transition on the player event thread. Durable state lives in PlayerProfiles. */
@Suppress("TooManyFunctions")
internal class ProfileCoordinator(
    private val records: PlayerProfiles,
    private val logger: Logger,
) : ProfileAccess {
    private val sessions = mutableMapOf<UUID, ProfileSession>()
    private val spectatorRequests = Collections.newSetFromMap(IdentityHashMap<Player, Boolean>())

    override fun state(playerId: UUID): ProfileState {
        val session =
            sessions[playerId] ?: return ProfileState(null, usableProfile = false, pendingOrQuarantined = true)
        val actual = session.actualMode
        val ready = session.status == Status.READY && session.activeMode == actual && !session.restoringRespawn
        return ProfileState(
            activeMode = actual,
            usableProfile = ready && actual != ProfileMode.SPECTATOR,
            pendingOrQuarantined = !ready,
        )
    }

    /** Consumes the single event emitted by this coordinator's synchronous Spectator request. */
    fun consumeQuarantineRequest(
        player: Player,
        target: ProfileMode,
    ): Boolean = target == ProfileMode.SPECTATOR && spectatorRequests.remove(player)

    fun join(player: Player) {
        val session =
            ProfileSession(player, records, logger) {
                spectatorRequests.add(player)
                try {
                    player.gameMode = GameMode.SPECTATOR
                } finally {
                    spectatorRequests.remove(player)
                }
            }
        sessions.put(player.uniqueId, session)?.detached = true
        session.runOrQuarantine(Unit) {
            if (!player.recoverInterruptedProfileRespawn()) {
                session.quarantine("invalid protected death experience")
                return@runOrQuarantine
            }

            val reconciliation = ProfileReconciliation(session, LiveProfile(player))
            when (val read = session.read()) {
                PlayerProfiles.Read.Missing -> reconciliation.bootstrap()
                is PlayerProfiles.Read.Valid -> reconciliation.join(read.record)
                PlayerProfiles.Read.Quarantined -> session.restrict(markerSaved = true)
                else -> session.quarantine("read result ${read.javaClass.simpleName}")
            }
        }
    }

    /** A cancelled disconnect must not expose the denied mode. Retry admission on the next join. */
    fun denyAdmission(player: Player) {
        findSession(player)?.restrict(markerSaved = false)
    }

    fun quit(player: Player) {
        val session = findSession(player) ?: return
        try {
            session.runOrQuarantine(Unit) {
                if (player.recoverInterruptedProfileRespawn()) {
                    finish(player)
                } else {
                    session.quarantine("invalid protected death experience")
                }
            }
        } finally {
            session.detached = true
            sessions.remove(player.uniqueId, session)
        }
    }

    fun beginRespawn(player: Player) {
        findSession(player)?.respawning = true
    }

    fun completeRespawn(player: Player) {
        val session = findSession(player) ?: return
        session.respawning = false
        if (player.hasProtectedProfileDeath() && !player.isDead) {
            session.quarantine("invalid protected death experience")
        } else {
            finish(player)
        }
    }

    fun prepare(
        player: Player,
        request: ModeAdmission,
    ): TransitionOutcome {
        val session = findSession(player) ?: return TransitionOutcome.PENDING
        return when {
            session.status == Status.BLOCKED -> TransitionOutcome.QUARANTINED
            session.status != Status.READY || session.restoringRespawn || player.isDead -> TransitionOutcome.PENDING
            player.world.uid != request.world.value || !request.allowed() -> TransitionOutcome.DENIED
            else -> session.runOrQuarantine(TransitionOutcome.QUARANTINED) { begin(session, request.requested) }
        }
    }

    /** Called after Paper applies a mode change, or before the player's quit save. */
    fun finish(player: Player) {
        val session = findSession(player) ?: return
        if (session.status != Status.PENDING || session.restoringRespawn) {
            return
        }

        session.status = Status.RECONCILING
        session.runOrQuarantine(Unit) {
            val read = session.read()
            if (read is PlayerProfiles.Read.Valid && read.record.transition != null) {
                ProfileReconciliation(session, LiveProfile(player)).reconcile(read.record, currentAttempt = true)
            } else {
                session.quarantine("could not read pending transition")
            }
        }
    }

    private fun begin(
        session: ProfileSession,
        requested: ProfileMode,
    ): TransitionOutcome {
        val live = LiveProfile(session.player)
        val record = (session.read() as? PlayerProfiles.Read.Valid)?.record
        val actual = session.actualMode
        val requiresRecovery = record?.transition != null || record?.quarantine != null
        return when {
            record == null -> session.quarantine("profile is unavailable before transition")
            record.activeMode != actual -> session.quarantine("profile does not match the live mode")
            requiresRecovery -> session.quarantine("profile requires recovery")
            requested == actual -> TransitionOutcome.ALLOWED
            live.hasTemporaryItems() -> TransitionOutcome.TEMPORARY_ITEMS
            else -> startTransition(session, live, record, requested)
        }
    }

    private fun startTransition(
        session: ProfileSession,
        live: LiveProfile,
        record: ProfileRecord,
        requested: ProfileMode,
    ): TransitionOutcome {
        val target =
            ProfileRules.target(record, requested, live.size)
                ?: return session.quarantine("target profile is missing")
        live.decode(target)
        val source = live.capture()
        val spectatorHasResources =
            session.actualMode == ProfileMode.SPECTATOR && (source.hasResources() || live.hasEffects())
        val pending = ProfileRules.prepare(record, requested, source, target)
        return when {
            spectatorHasResources -> {
                session.quarantine("Spectator has live resources or effects")
            }

            pending == null -> {
                session.quarantine("profile generation cannot advance")
            }

            else -> {
                session.status = Status.PENDING
                if (session.saveIfAttached(pending)) {
                    // Releasing an item already in use can spend resources without a new interaction event.
                    session.player.clearActiveItem()
                    TransitionOutcome.STARTED
                } else {
                    TransitionOutcome.QUARANTINED
                }
            }
        }
    }

    fun ownsSession(player: Player): Boolean = findSession(player) != null

    private fun findSession(player: Player): ProfileSession? {
        val session = sessions[player.uniqueId]
        return session?.takeIf { it.player === player }
    }
}

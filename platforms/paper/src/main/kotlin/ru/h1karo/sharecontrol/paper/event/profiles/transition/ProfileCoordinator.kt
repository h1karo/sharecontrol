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
import ru.h1karo.sharecontrol.core.profiles.ProfileRules.Preparation
import ru.h1karo.sharecontrol.core.profiles.ProfileState
import ru.h1karo.sharecontrol.paper.event.profiles.transition.WorldVisits.WorldVisit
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

    override fun state(playerId: UUID): ProfileState = sessions[playerId]?.state() ?: ProfileState.Unavailable(null)

    /** Consumes the single event emitted by this coordinator's synchronous Spectator request. */
    fun consumeQuarantineRequest(
        player: Player,
        target: ProfileMode,
    ): Boolean {
        if (target != ProfileMode.SPECTATOR) {
            return false
        }

        return spectatorRequests.remove(player)
    }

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
        sessions.put(player.uniqueId, session)?.detach()
        session.runOrQuarantine(Unit) {
            player.recoverInterruptedProfileRespawn()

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
        findSession(player)?.denyAdmission()
    }

    fun quit(player: Player) {
        val session = findSession(player) ?: return
        try {
            session.runOrQuarantine(Unit) {
                player.recoverInterruptedProfileRespawn()
                finish(player)
            }
        } finally {
            session.detach()
            sessions.remove(player.uniqueId, session)
        }
    }

    fun beginRespawn(player: Player) {
        findSession(player)?.beginRespawn()
    }

    fun completeRespawn(player: Player): ProfileMembership.Attempt? {
        val session = findSession(player) ?: return null
        session.completeRespawn()
        return if (player.hasProtectedProfileDeath() && !player.isDead) {
            session.quarantine("invalid protected death experience")
            null
        } else {
            finish(player)
        }
    }

    sealed interface TransitionOutcome {
        data object Allowed : TransitionOutcome

        class Started(
            val attempt: ProfileMembership.Attempt,
        ) : TransitionOutcome

        enum class Refusal : TransitionOutcome {
            DENIED,
            TEMPORARY_ITEMS,
            PENDING,
            QUARANTINED,
        }
    }

    fun prepare(
        player: Player,
        request: ModeAdmission,
        fallbackVisit: WorldVisit?,
    ): TransitionOutcome {
        val session = findSession(player) ?: return TransitionOutcome.Refusal.PENDING
        val quarantined = TransitionOutcome.Refusal.QUARANTINED
        return when {
            session.blocked -> quarantined
            !session.canPrepare || player.isDead -> TransitionOutcome.Refusal.PENDING
            player.world.uid != request.world.value || !request.allowed() -> TransitionOutcome.Refusal.DENIED
            else -> session.runOrQuarantine(quarantined) { begin(session, request.requested, fallbackVisit) }
        }
    }

    /** Returns the attempt claimed for reconciliation, including when its journal requires quarantine. */
    fun finish(
        player: Player,
        expected: ProfileMembership.Attempt? = null,
    ): ProfileMembership.Attempt? {
        val session = findSession(player)
        val pending = session?.beginReconciliation(expected) ?: return null

        session.runOrQuarantine(Unit) {
            val read = session.read()
            if (read is PlayerProfiles.Read.Valid && read.record == pending.record) {
                ProfileReconciliation(session, LiveProfile(player)).reconcile(read.record, currentAttempt = true)
            } else {
                session.quarantine("could not read pending transition")
            }
        }

        return pending.attempt
    }

    private fun begin(
        session: ProfileSession,
        requested: ProfileMode,
        fallbackVisit: WorldVisit?,
    ): TransitionOutcome {
        val live = LiveProfile(session.player)
        val record = (session.read() as? PlayerProfiles.Read.Valid)?.record
        val actual = session.actualMode
        val requiresRecovery = record?.transition != null || record?.quarantine != null
        return when {
            record == null -> session.quarantineChange("profile is unavailable before transition")
            record.activeMode != actual -> session.quarantineChange("profile does not match the live mode")
            requiresRecovery -> session.quarantineChange("profile requires recovery")
            requested == actual -> TransitionOutcome.Allowed
            live.hasTemporaryItems() -> TransitionOutcome.Refusal.TEMPORARY_ITEMS
            else -> startTransition(session, live, record, requested, fallbackVisit)
        }
    }

    private fun startTransition(
        session: ProfileSession,
        live: LiveProfile,
        record: ProfileRecord,
        requested: ProfileMode,
        fallbackVisit: WorldVisit?,
    ): TransitionOutcome {
        val target =
            ProfileRules.findTarget(record, requested, live.size)
                ?: return session.quarantineChange("target profile is missing")
        live.decode(target.snapshot)
        val source = live.capture()
        val spectatorHasResources =
            session.actualMode == ProfileMode.SPECTATOR && (source.hasResources() || live.hasEffects())
        return if (spectatorHasResources) {
            session.quarantineChange("Spectator has live resources or effects")
        } else {
            when (val decision = ProfileRules.prepare(record, target, source)) {
                Preparation.Blocked -> session.quarantineChange("profile requires recovery")
                Preparation.TargetChanged -> session.quarantineChange("target profile changed")
                Preparation.Exhausted -> session.quarantineChange("profile generation cannot advance")
                is Preparation.Prepared -> checkpointPending(session, decision.record, fallbackVisit)
            }
        }
    }

    private fun ProfileSession.quarantineChange(reason: String): TransitionOutcome.Refusal {
        quarantine(reason)
        return TransitionOutcome.Refusal.QUARANTINED
    }

    private fun checkpointPending(
        session: ProfileSession,
        pending: ProfileRecord,
        fallbackVisit: WorldVisit?,
    ): TransitionOutcome {
        val attempt = session.markPending(pending, fallbackVisit)
        if (!session.saveIfAttached(pending)) {
            return TransitionOutcome.Refusal.QUARANTINED
        }

        // The checkpoint establishes the attempt. Stopping item use can reenter Paper and disable the plugin.
        val started = TransitionOutcome.Started(attempt)
        session.player.clearActiveItem()
        return started
    }

    /** Retire only the session that issued the interrupted setter. Leave its checkpoint for login. */
    fun detachLogin(
        player: Player,
        membership: ProfileMembership,
    ) {
        val session = findSession(player) ?: return
        if (session.membership === membership) {
            session.detach()
        }
    }

    fun findMembership(player: Player): ProfileMembership? = findSession(player)?.membership

    private fun findSession(player: Player): ProfileSession? {
        val session = sessions[player.uniqueId]
        return session?.takeIf { it.player === player }
    }
}

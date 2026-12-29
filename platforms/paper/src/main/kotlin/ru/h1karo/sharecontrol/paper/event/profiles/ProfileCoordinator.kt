// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.profiles

import org.bukkit.GameMode
import org.bukkit.entity.Player
import ru.h1karo.sharecontrol.core.profiles.ModeAdmission
import ru.h1karo.sharecontrol.core.profiles.PlayerProfiles
import ru.h1karo.sharecontrol.core.profiles.ProfileAccess
import ru.h1karo.sharecontrol.core.profiles.ProfileMode
import ru.h1karo.sharecontrol.core.profiles.ProfileRecord
import ru.h1karo.sharecontrol.core.profiles.ProfileRules
import ru.h1karo.sharecontrol.core.profiles.ProfileState
import ru.h1karo.sharecontrol.core.profiles.ProfileTransition
import ru.h1karo.sharecontrol.core.profiles.TransitionOutcome
import ru.h1karo.sharecontrol.paper.context.playerMode
import java.util.UUID
import java.util.logging.Level
import java.util.logging.Logger

/** Owns each online transition on the player event thread. Durable state lives in PlayerProfiles. */
@Suppress("TooManyFunctions")
internal class ProfileCoordinator(
    private val records: PlayerProfiles,
    private val logger: Logger,
) : ProfileAccess {
    private val sessions = mutableMapOf<UUID, ProfileSession>()
    private val spectatorRequests = mutableSetOf<Player>()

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
    fun isQuarantineRequest(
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

            val reconciliation = ProfileReconciliation(session)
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
        sessionFor(player)?.restrict(markerSaved = false)
    }

    fun quit(player: Player) {
        val session = sessionFor(player) ?: return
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
        sessionFor(player)?.respawning = true
    }

    fun completeRespawn(player: Player) {
        val session = sessionFor(player) ?: return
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
        val session = sessionFor(player) ?: return TransitionOutcome.PENDING
        return when {
            session.status == Status.QUARANTINED -> TransitionOutcome.QUARANTINED
            session.status != Status.READY || session.restoringRespawn || player.isDead -> TransitionOutcome.PENDING
            player.world.uid != request.world.value || !request.allowed() -> TransitionOutcome.DENIED
            else -> session.runOrQuarantine(TransitionOutcome.QUARANTINED) { begin(session, request.requested) }
        }
    }

    /** Called after Paper applies a mode change, or before the player's quit save. */
    fun finish(player: Player) {
        val session = sessionFor(player) ?: return
        if (session.status != Status.PENDING || session.restoringRespawn) {
            return
        }

        session.status = Status.RECONCILING
        session.runOrQuarantine(Unit) {
            val read = session.read()
            if (read is PlayerProfiles.Read.Valid && read.record.transition != null) {
                ProfileReconciliation(session).reconcile(read.record, currentAttempt = true)
            } else {
                session.quarantine("could not read pending transition")
            }
        }
    }

    private fun begin(
        session: ProfileSession,
        requested: ProfileMode,
    ): TransitionOutcome {
        val record = (session.read() as? PlayerProfiles.Read.Valid)?.record
        val actual = session.actualMode
        val requiresRecovery = record?.transition != null || record?.quarantine != null
        return when {
            record == null -> session.quarantine("profile is unavailable before transition")
            record.activeMode != actual -> session.quarantine("profile does not match the live mode")
            requiresRecovery -> session.quarantine("profile requires recovery")
            requested == actual -> TransitionOutcome.ALLOWED
            session.live.hasTemporaryItems() -> TransitionOutcome.TEMPORARY_ITEMS
            else -> startTransition(session, record, requested)
        }
    }

    private fun startTransition(
        session: ProfileSession,
        record: ProfileRecord,
        requested: ProfileMode,
    ): TransitionOutcome {
        val live = session.live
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
                if (session.write(pending)) {
                    // Releasing an item already in use can spend resources without a new interaction event.
                    session.player.clearActiveItem()
                    TransitionOutcome.STARTED
                } else {
                    TransitionOutcome.QUARANTINED
                }
            }
        }
    }

    private fun sessionFor(player: Player): ProfileSession? {
        val session = sessions[player.uniqueId]
        return session?.takeIf { it.player === player }
    }
}

private class ProfileReconciliation(
    private val session: ProfileSession,
) {
    private val live = session.live

    fun join(record: ProfileRecord) {
        val restoring = session.restoringRespawn && record.quarantine == null
        if (restoring && session.actualMode == record.transition?.target) {
            session.status = Status.PENDING
        } else {
            reconcile(record, currentAttempt = false)
        }
    }

    fun bootstrap() {
        val mode = session.actualMode
        val effects = if (mode == ProfileMode.SPECTATOR) live.effects() else emptyList()
        val record = ProfileRules.bootstrap(mode, live.capture(), effects)
        if (!session.write(record)) {
            return
        }

        if (record.quarantine != null) {
            session.quarantine("first login in Spectator has live resources or effects")
        } else {
            session.ready(mode)
        }
    }

    fun reconcile(
        record: ProfileRecord,
        currentAttempt: Boolean,
    ) {
        val actual = session.actualMode
        if (record.quarantine != null) {
            session.quarantine("saved Spectator quarantine")
            return
        }

        for (snapshot in record.inactive.values) {
            live.decode(snapshot)
        }

        val transition = record.transition
        when {
            transition == null -> verifyCompleted(record, actual)
            actual == transition.source -> restoreSource(record, transition, currentAttempt)
            actual == transition.target -> confirmTarget(record, transition)
            else -> session.quarantine("mode conflicts with transition ${transition.description()}")
        }
    }

    private fun verifyCompleted(
        record: ProfileRecord,
        actual: ProfileMode,
    ) {
        val nonemptySpectator =
            actual == ProfileMode.SPECTATOR && (live.capture().hasResources() || live.hasEffects())
        when {
            record.activeMode != actual -> session.quarantine("mode conflicts with the completed profile")
            nonemptySpectator -> session.quarantine("completed Spectator has live resources or effects")
            else -> session.ready(actual)
        }
    }

    private fun restoreSource(
        record: ProfileRecord,
        transition: ProfileTransition,
        currentAttempt: Boolean,
    ) {
        val prepared = transition.phase == ProfileTransition.Phase.PREPARED
        val source = transition.sourceSnapshot
        if (!prepared || (!currentAttempt && !live.matches(source, live.decode(source)))) {
            session.quarantine("source conflicts with transition ${transition.description()}")
            return
        }

        if (session.write(record.copy(transition = null))) {
            session.ready(transition.source)
        }
    }

    private fun confirmTarget(
        record: ProfileRecord,
        transition: ProfileTransition,
    ) {
        val target = transition.targetSnapshot
        val targetItems = live.decode(target)
        val prepared = transition.phase == ProfileTransition.Phase.PREPARED
        if (prepared) {
            if (!prepareApplication(transition)) {
                return
            }

            live.apply(target, targetItems)
        } else {
            // This snapshot becomes an inactive profile when recovery clears the journal.
            live.decode(transition.sourceSnapshot)
        }

        val confirmed = live.matches(target, targetItems) && session.actualMode == transition.target
        if (!confirmed) {
            session.quarantine("target conflicts with transition ${transition.description()}")
            return
        }

        val applied = if (prepared) persistApplied(record, transition) else confirmEffectsCleared(transition)
        if (applied && session.write(ProfileRules.complete(record, transition))) {
            session.ready(transition.target)
        }
    }

    private fun persistApplied(
        record: ProfileRecord,
        transition: ProfileTransition,
    ): Boolean {
        if (transition.source != ProfileMode.SPECTATOR) {
            live.clearEffects()
        }

        if (session.deferUntilRespawn()) {
            return false
        }

        val target = transition.targetSnapshot
        val confirmed = live.matches(target, live.decode(target)) && session.actualMode == transition.target
        if (!confirmed) {
            session.quarantine("effect removal changed data during transition ${transition.description()}")
        }

        return if (confirmed && confirmEffectsCleared(transition)) {
            val applied = transition.copy(phase = ProfileTransition.Phase.APPLIED)
            session.write(record.copy(transition = applied))
        } else {
            false
        }
    }

    private fun confirmEffectsCleared(transition: ProfileTransition): Boolean {
        val effectsRetained = transition.source != ProfileMode.SPECTATOR && live.hasEffects()
        if (effectsRetained) {
            session.quarantine("active effects remain after transition ${transition.description()}")
        }

        return !effectsRetained
    }

    private fun prepareApplication(transition: ProfileTransition): Boolean {
        if (!inventoryMatches(transition)) {
            session.quarantine("live data conflicts with transition ${transition.description()}")
            return false
        }

        session.player.closeInventory()
        // A close listener can disconnect this player. The next join reconciles the journal.
        val deferred = session.deferUntilRespawn()
        val stillInTarget = !session.detached && session.actualMode == transition.target
        val canApply = !deferred && stillInTarget && inventoryMatches(transition)
        if (!canApply && !session.detached && !deferred) {
            session.quarantine("inventory close changed data during transition ${transition.description()}")
        }

        return canApply
    }

    private fun inventoryMatches(transition: ProfileTransition): Boolean {
        if (live.hasTemporaryItems()) {
            return false
        }

        val source = transition.sourceSnapshot
        val target = transition.targetSnapshot
        return live.matches(source, live.decode(source)) || live.matches(target, live.decode(target))
    }

    private fun ProfileTransition.description(): String = "$generation $phase"
}

private class ProfileSession(
    val player: Player,
    private val records: PlayerProfiles,
    private val logger: Logger,
    private val requestSpectator: () -> Unit,
) {
    val live = LiveProfile(player)
    val actualMode: ProfileMode
        get() = player.gameMode.playerMode()

    var status = Status.RECONCILING
    var activeMode: ProfileMode? = null
        private set
    var detached = false
    var respawning = false
    val restoringRespawn: Boolean
        get() = respawning || player.hasProtectedProfileDeath()

    fun deferUntilRespawn(): Boolean {
        if (!restoringRespawn) {
            return false
        }

        status = Status.PENDING
        return true
    }

    fun read(): PlayerProfiles.Read = records.read(player.uniqueId)

    fun ready(mode: ProfileMode) {
        activeMode = mode
        status = Status.READY
    }

    fun write(record: ProfileRecord): Boolean {
        if (detached) {
            return false
        }

        val result = records.write(player.uniqueId, record)
        if (result != PlayerProfiles.Write.WRITTEN) {
            val generation = record.transition?.generation ?: record.generation
            val phase = record.transition?.phase ?: "completed"
            quarantine("write failed at $generation / $phase ($result)")
        }

        return result == PlayerProfiles.Write.WRITTEN
    }

    // Paper inventory, codec and holder operations can throw different runtime exceptions.
    @Suppress("TooGenericExceptionCaught")
    fun <T> runOrQuarantine(
        failureResult: T,
        operation: () -> T,
    ): T =
        try {
            operation()
        } catch (failure: RuntimeException) {
            quarantine("could not complete profile operation", failure)
            failureResult
        }

    fun quarantine(
        reason: String,
        failure: RuntimeException? = null,
    ): TransitionOutcome {
        if (status != Status.QUARANTINED && !detached) {
            status = Status.QUARANTINED
            val playerId = player.uniqueId
            logger.log(Level.WARNING, "Player profile $playerId quarantined: $reason.", failure)
            restrict(markerSaved = records.quarantine(playerId) == PlayerProfiles.Write.WRITTEN)
        }

        return TransitionOutcome.QUARANTINED
    }

    fun restrict(markerSaved: Boolean) {
        status = Status.QUARANTINED
        player.clearActiveItem()
        if (markerSaved && actualMode != ProfileMode.SPECTATOR) {
            requestSpectator()
        }
    }
}

private enum class Status {
    READY,
    PENDING,
    RECONCILING,
    QUARANTINED,
}

// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.profiles.transition

import org.bukkit.entity.Player
import ru.h1karo.sharecontrol.core.profiles.PlayerProfiles
import ru.h1karo.sharecontrol.core.profiles.ProfileMode
import ru.h1karo.sharecontrol.core.profiles.ProfileRecord
import ru.h1karo.sharecontrol.core.profiles.ProfileState
import ru.h1karo.sharecontrol.paper.context.playerMode
import ru.h1karo.sharecontrol.paper.storage.profiles.InvalidProtectedExperienceException
import ru.h1karo.sharecontrol.paper.storage.profiles.hasProtectedProfileDeath
import java.util.logging.Level
import java.util.logging.Logger

@Suppress("TooManyFunctions")
internal class ProfileSession(
    val player: Player,
    private val records: PlayerProfiles,
    private val logger: Logger,
    private val requestSpectator: () -> Unit,
) {
    val actualMode: ProfileMode
        get() = player.gameMode.playerMode()

    private var status: Status = Status.Reconciling
    private var admissionDenied = false
    private var respawning = false
    var detached = false
        private set

    val restoringRespawn: Boolean
        get() = respawning || player.hasProtectedProfileDeath()

    val blocked: Boolean
        get() = admissionDenied || status == Status.Blocked

    private val readyMode: ProfileMode?
        get() = if (detached || admissionDenied) null else (status as? Status.Ready)?.mode

    val canPrepare: Boolean
        get() = readyMode != null && !restoringRespawn

    fun state(): ProfileState {
        val actual = actualMode
        val admitted = readyMode == actual && !restoringRespawn
        return if (admitted) ProfileState.admitted(actual) else ProfileState.Unavailable(actual)
    }

    fun detach() {
        detached = true
    }

    fun beginRespawn() {
        respawning = true
    }

    fun completeRespawn() {
        respawning = false
    }

    class Membership {
        class WorldVisit

        var visit = WorldVisit()
            private set

        fun beginWorldVisit() {
            visit = WorldVisit()
        }
    }

    val membership = Membership()

    /** Vetoed attempts can reuse both the generation and the exact journal contents. */
    class Attempt(
        val membership: Membership,
    ) {
        var nestedFallbackVisit: Membership.WorldVisit? = null
            private set

        fun bindNestedFallback(visit: Membership.WorldVisit) {
            nestedFallbackVisit = visit
        }
    }

    class Reconciliation(
        val record: ProfileRecord,
        val attempt: Attempt,
    )

    fun markPending(record: ProfileRecord): Attempt {
        requireNotNull(record.transition)
        val attempt = Attempt(membership)
        status = Status.Pending(record, attempt)
        return attempt
    }

    fun beginReconciliation(expected: Attempt? = null): Reconciliation? {
        val pending = (status as? Status.Pending)?.takeIf { expected == null || it.attempt === expected }
        if (pending == null || detached || restoringRespawn) {
            return null
        }

        status = Status.Reconciling
        return Reconciliation(pending.record, pending.attempt)
    }

    fun deferUntilRespawn(record: ProfileRecord): Boolean {
        if (detached || status != Status.Reconciling || !restoringRespawn) {
            return false
        }

        markPending(record)
        return true
    }

    fun read(): PlayerProfiles.Read = records.read(player.uniqueId)

    /** A close or effect listener can detach the player or replace the journal synchronously. */
    fun confirmJournalOrQuarantine(expected: ProfileRecord): Boolean {
        if (detached || status != Status.Reconciling) {
            return false
        }

        val current = read()
        val matches = current is PlayerProfiles.Read.Valid && current.record == expected
        if (!matches) {
            quarantine("profile journal changed during reconciliation")
        }

        return matches && !detached && status == Status.Reconciling
    }

    fun checkpointJournal(
        expected: ProfileRecord,
        replacement: ProfileRecord,
    ): Boolean {
        val confirmed = confirmJournalOrQuarantine(expected)
        return confirmed && saveIfAttached(replacement)
    }

    fun markReady(mode: ProfileMode) {
        status = Status.Ready(mode)
    }

    /**
     * Skip detached sessions. Report success only while the same state owns the confirmed primary save.
     * @throws CheckpointException if the player store cannot confirm the write.
     */
    fun saveIfAttached(record: ProfileRecord): Boolean {
        if (detached) {
            return false
        }

        val saving = status
        try {
            records.write(player.uniqueId, record)
        } catch (failure: PlayerProfiles.SaveException) {
            val generation = record.transition?.generation ?: record.generation
            val phase = record.transition?.phase ?: "completed"
            throw CheckpointException("write failed at $generation / $phase (${failure.reason})", failure)
        }

        return !detached && status === saving
    }

    // Paper inventory, codec and holder operations can throw different runtime exceptions.
    @Suppress("TooGenericExceptionCaught")
    fun <T> runOrQuarantine(
        failureResult: T,
        operation: () -> T,
    ): T =
        try {
            operation()
        } catch (_: InvalidProtectedExperienceException) {
            quarantine("invalid protected death experience")
            failureResult
        } catch (failure: CheckpointException) {
            quarantine(failure.reason)
            failureResult
        } catch (failure: RuntimeException) {
            quarantine("could not complete profile operation", failure)
            failureResult
        }

    @Suppress("TooGenericExceptionCaught")
    fun quarantine(
        reason: String,
        failure: RuntimeException? = null,
    ) {
        if (status == Status.Blocked || detached) {
            return
        }

        status = Status.Blocked
        val playerId = player.uniqueId
        warn("Player profile $playerId quarantined: $reason.", failure)
        if (detached) {
            return
        }

        try {
            val markerSaved =
                try {
                    records.quarantine(playerId)
                    true
                } catch (problem: PlayerProfiles.SaveException) {
                    warn("Quarantine marker unconfirmed for $playerId (${problem.reason}).", null)
                    false
                }

            if (!detached) {
                restrict(markerSaved)
            }
        } catch (recovery: RuntimeException) {
            // The caller must still veto the event, even when MONITOR was the first to see it.
            warn("Could not finish quarantine for $playerId.", recovery)
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private fun warn(
        message: String,
        failure: RuntimeException?,
    ) {
        try {
            logger.log(Level.WARNING, message, failure)
        } catch (_: RuntimeException) {
            // A logging failure alone cannot prevent isolation or reopen a rejected transition.
        }
    }

    /** Refusal must survive reconciliation without displacing a nested attempt, even if the kick is cancelled. */
    fun denyAdmission() {
        admissionDenied = true
        player.clearActiveItem()
    }

    fun restrict(markerSaved: Boolean) {
        status = Status.Blocked
        player.clearActiveItem()
        if (markerSaved && !detached && actualMode != ProfileMode.SPECTATOR) {
            requestSpectator()
        }
    }

    private class CheckpointException(
        val reason: String,
        cause: PlayerProfiles.SaveException,
    ) : IllegalStateException(reason, cause)

    private sealed interface Status {
        class Ready(
            val mode: ProfileMode,
        ) : Status

        class Pending(
            val record: ProfileRecord,
            val attempt: Attempt,
        ) : Status

        data object Reconciling : Status

        data object Blocked : Status
    }
}

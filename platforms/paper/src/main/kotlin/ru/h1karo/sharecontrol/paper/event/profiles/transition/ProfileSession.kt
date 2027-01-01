// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.profiles.transition

import org.bukkit.entity.Player
import ru.h1karo.sharecontrol.core.profiles.PlayerProfiles
import ru.h1karo.sharecontrol.core.profiles.ProfileMode
import ru.h1karo.sharecontrol.core.profiles.ProfileRecord
import ru.h1karo.sharecontrol.core.profiles.TransitionOutcome
import ru.h1karo.sharecontrol.paper.context.playerMode
import ru.h1karo.sharecontrol.paper.storage.profiles.InvalidProtectedExperienceException
import ru.h1karo.sharecontrol.paper.storage.profiles.hasProtectedProfileDeath
import java.util.logging.Level
import java.util.logging.Logger

internal class ProfileSession(
    val player: Player,
    private val records: PlayerProfiles,
    private val logger: Logger,
    private val requestSpectator: () -> Unit,
) {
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

    fun markReady(mode: ProfileMode) {
        activeMode = mode
        status = Status.READY
    }

    /**
     * Skip detached sessions. Otherwise require the complete record in the primary player save.
     * @throws CheckpointException if the player store cannot confirm the write.
     */
    fun saveIfAttached(record: ProfileRecord): Boolean {
        if (detached) {
            return false
        }

        try {
            records.write(player.uniqueId, record)
        } catch (failure: PlayerProfiles.SaveException) {
            val generation = record.transition?.generation ?: record.generation
            val phase = record.transition?.phase ?: "completed"
            throw CheckpointException("write failed at $generation / $phase (${failure.reason})", failure)
        }

        return true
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
    ): TransitionOutcome {
        if (status != Status.BLOCKED && !detached) {
            status = Status.BLOCKED
            val playerId = player.uniqueId
            warn("Player profile $playerId quarantined: $reason.", failure)
            try {
                val markerSaved =
                    try {
                        records.quarantine(playerId)
                        true
                    } catch (problem: PlayerProfiles.SaveException) {
                        warn("Quarantine marker unconfirmed for $playerId (${problem.reason}).", null)
                        false
                    }
                restrict(markerSaved)
            } catch (recovery: RuntimeException) {
                // The caller must still veto the event, even when MONITOR was the first to see it.
                warn("Could not finish quarantine for $playerId.", recovery)
            }
        }

        return TransitionOutcome.QUARANTINED
    }

    @Suppress("TooGenericExceptionCaught")
    private fun warn(
        message: String,
        failure: RuntimeException?,
    ) {
        try {
            logger.log(Level.WARNING, message, failure)
        } catch (_: RuntimeException) {
            // A logging handler cannot prevent the marker write or reopen a rejected transition.
        }
    }

    /** A vetoed login also blocks actions, without creating a technical quarantine marker. */
    fun restrict(markerSaved: Boolean) {
        status = Status.BLOCKED
        player.clearActiveItem()
        if (markerSaved && actualMode != ProfileMode.SPECTATOR) {
            requestSpectator()
        }
    }

    private class CheckpointException(
        val reason: String,
        cause: PlayerProfiles.SaveException,
    ) : IllegalStateException(reason, cause)

    enum class Status {
        READY,
        PENDING,
        RECONCILING,
        BLOCKED,
    }
}

// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.profiles.transition

import ru.h1karo.sharecontrol.core.profiles.ProfileMode
import ru.h1karo.sharecontrol.core.profiles.ProfileRecord
import ru.h1karo.sharecontrol.core.profiles.ProfileRules
import ru.h1karo.sharecontrol.core.profiles.ProfileTransition

internal class ProfileReconciliation(
    private val session: ProfileSession,
    private val live: LiveProfile,
) {
    fun join(record: ProfileRecord) {
        val restoring = session.restoringRespawn && record.quarantine == null
        if (restoring && session.actualMode == record.transition?.target) {
            session.markPending(record)
        } else {
            reconcile(record, currentAttempt = false)
        }
    }

    fun bootstrap() {
        val mode = session.actualMode
        val effects = if (mode == ProfileMode.SPECTATOR) live.effects() else emptyList()
        val record = ProfileRules.bootstrap(mode, live.capture(), effects)
        if (!session.saveIfAttached(record)) {
            return
        }

        if (record.quarantine != null) {
            session.quarantine("first login in Spectator has live resources or effects")
        } else {
            session.markReady(mode)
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
            transition == null -> markReadyOrQuarantine(record, actual)
            actual == transition.source -> restoreSource(record, transition, currentAttempt)
            actual == transition.target -> confirmTarget(record, transition)
            else -> session.quarantine("mode conflicts with transition ${transition.description()}")
        }
    }

    private fun markReadyOrQuarantine(
        record: ProfileRecord,
        actual: ProfileMode,
    ) {
        val nonemptySpectator =
            actual == ProfileMode.SPECTATOR && (live.capture().hasResources() || live.hasEffects())
        when {
            record.activeMode != actual -> session.quarantine("mode conflicts with the completed profile")
            nonemptySpectator -> session.quarantine("completed Spectator has live resources or effects")
            else -> session.markReady(actual)
        }
    }

    private fun restoreSource(
        record: ProfileRecord,
        transition: ProfileTransition,
        currentAttempt: Boolean,
    ) {
        val prepared = transition.phase == ProfileTransition.Phase.PREPARED
        val source = transition.sourceSnapshot
        if (!prepared || (!currentAttempt && !live.decode(source).matches(session.player))) {
            session.quarantine("source conflicts with transition ${transition.description()}")
            return
        }

        if (session.checkpointJournal(record, record.copy(transition = null))) {
            session.markReady(transition.source)
        }
    }

    private fun confirmTarget(
        record: ProfileRecord,
        transition: ProfileTransition,
    ) {
        val target = live.decode(transition.targetSnapshot)
        val prepared = transition.phase == ProfileTransition.Phase.PREPARED
        if (prepared) {
            if (!closeInventoryAndRecheckJournal(record, transition, target)) {
                return
            }

            target.applyTo(session.player)
        } else {
            // This snapshot becomes an inactive profile when recovery clears the journal.
            live.decode(transition.sourceSnapshot)
        }

        val confirmed = target.matches(session.player) && session.actualMode == transition.target
        if (!confirmed) {
            session.quarantine("target conflicts with transition ${transition.description()}")
            return
        }

        val applied = checkEffectsAndCheckpointApplied(record, transition, target)
        if (applied != null && session.checkpointJournal(applied, ProfileRules.complete(applied))) {
            session.markReady(transition.target)
        }
    }

    private fun checkEffectsAndCheckpointApplied(
        record: ProfileRecord,
        transition: ProfileTransition,
        target: LiveProfile.Decoded,
    ): ProfileRecord? {
        val prepared = transition.phase == ProfileTransition.Phase.PREPARED
        if (prepared) {
            val current = session.confirmJournalOrQuarantine(record)
            if (!current || !clearEffectsAndRecheckTarget(record, transition, target)) {
                return null
            }
        }

        val effectsRetained = transition.source != ProfileMode.SPECTATOR && live.hasEffects()
        return when {
            effectsRetained -> {
                session.quarantine("active effects remain after transition ${transition.description()}")
                null
            }

            !prepared -> {
                record
            }

            else -> {
                val applied = record.copy(transition = transition.copy(phase = ProfileTransition.Phase.APPLIED))
                if (session.checkpointJournal(record, applied)) applied else null
            }
        }
    }

    private fun clearEffectsAndRecheckTarget(
        record: ProfileRecord,
        transition: ProfileTransition,
        target: LiveProfile.Decoded,
    ): Boolean {
        if (transition.source != ProfileMode.SPECTATOR) {
            live.clearEffects()
        }

        if (session.deferUntilRespawn(record)) {
            return false
        }

        val confirmed = target.matches(session.player) && session.actualMode == transition.target
        if (!confirmed) {
            session.quarantine("effect removal changed data during transition ${transition.description()}")
        }

        return confirmed
    }

    private fun closeInventoryAndRecheckJournal(
        record: ProfileRecord,
        transition: ProfileTransition,
        target: LiveProfile.Decoded,
    ): Boolean {
        val source = if (live.hasTemporaryItems()) null else live.decode(transition.sourceSnapshot)
        if (source == null || (!source.matches(session.player) && !target.matches(session.player))) {
            session.quarantine("live data conflicts with transition ${transition.description()}")
            return false
        }

        session.player.closeInventory()
        // A close listener can disconnect this player. The next join reconciles the journal.
        val deferred = session.deferUntilRespawn(record)
        val stillInTarget = !session.detached && session.actualMode == transition.target
        val canCheck = !deferred && stillInTarget && !live.hasTemporaryItems()
        val canApply = canCheck && (source.matches(session.player) || target.matches(session.player))
        if (!canApply && !session.detached && !deferred) {
            session.quarantine("inventory close changed data during transition ${transition.description()}")
        }

        return canApply && session.confirmJournalOrQuarantine(record)
    }

    private fun ProfileTransition.description(): String = "$generation $phase"
}

// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.profiles.transition

import ru.h1karo.sharecontrol.core.profiles.ProfileMode
import ru.h1karo.sharecontrol.core.profiles.ProfileRecord
import ru.h1karo.sharecontrol.core.profiles.ProfileRules
import ru.h1karo.sharecontrol.core.profiles.ProfileTransition
import ru.h1karo.sharecontrol.paper.event.profiles.transition.ProfileSession.Status

internal class ProfileReconciliation(
    private val session: ProfileSession,
    private val live: LiveProfile,
) {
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
        if (!prepared || (!currentAttempt && !live.matches(source, live.decode(source)))) {
            session.quarantine("source conflicts with transition ${transition.description()}")
            return
        }

        if (session.saveIfAttached(record.copy(transition = null))) {
            session.markReady(transition.source)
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

        val applied = if (prepared) persistApplied(record, transition) else verifyEffectsOrQuarantine(transition)
        if (applied) {
            val completed = ProfileRules.complete(record, transition)
            if (session.saveIfAttached(completed)) {
                session.markReady(transition.target)
            }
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
        val effectsCleared =
            if (confirmed) {
                verifyEffectsOrQuarantine(transition)
            } else {
                session.quarantine("effect removal changed data during transition ${transition.description()}")
                false
            }

        return if (effectsCleared) {
            val applied = transition.copy(phase = ProfileTransition.Phase.APPLIED)
            session.saveIfAttached(record.copy(transition = applied))
        } else {
            false
        }
    }

    private fun verifyEffectsOrQuarantine(transition: ProfileTransition): Boolean {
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

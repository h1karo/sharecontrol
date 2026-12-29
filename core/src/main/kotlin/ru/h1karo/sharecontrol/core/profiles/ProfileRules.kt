// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.core.profiles

import ru.h1karo.sharecontrol.core.access.ActionAccessResult
import ru.h1karo.sharecontrol.core.context.WorldId
import ru.h1karo.sharecontrol.core.profiles.inventory.EffectSnapshot
import ru.h1karo.sharecontrol.core.profiles.inventory.InventorySnapshot

/** Admission facts for the world in which the mode would become active. */
data class ModeAdmission(
    val world: WorldId,
    val requested: ProfileMode,
    val permission: ActionAccessResult,
    val creativeAllowed: Boolean,
    val forceSurvival: Boolean = false,
) {
    fun allowed(): Boolean {
        if (forceSurvival && requested == ProfileMode.SURVIVAL) {
            return true
        }

        return permission == ActionAccessResult.Allowed && permitsRequestedMode()
    }

    private fun permitsRequestedMode(): Boolean = requested != ProfileMode.CREATIVE || creativeAllowed
}

enum class TransitionOutcome {
    ALLOWED,
    STARTED,
    DENIED,
    TEMPORARY_ITEMS,
    PENDING,
    QUARANTINED,
}

object ProfileRules {
    fun bootstrap(
        mode: ProfileMode,
        current: InventorySnapshot,
        effects: List<EffectSnapshot>,
    ): ProfileRecord {
        val empty = InventorySnapshot.empty(current.slots.size)
        val inactive = ProfileRecord.playableModes.filter { it != mode }.associateWith { empty }

        if (mode == ProfileMode.SPECTATOR && (current.hasResources() || effects.isNotEmpty())) {
            return ProfileRecord(mode, 0, inactive, quarantine = current, quarantineEffects = effects)
        }

        return ProfileRecord(mode, 0, inactive)
    }

    /** Returns the target snapshot before the adapter validates its item data. */
    fun target(
        record: ProfileRecord,
        requested: ProfileMode,
        slots: Int,
    ): InventorySnapshot? {
        if (requested == ProfileMode.SPECTATOR) {
            return InventorySnapshot.empty(slots)
        }

        return record.inactive[requested]
    }

    fun prepare(
        record: ProfileRecord,
        requested: ProfileMode,
        source: InventorySnapshot,
        targetSnapshot: InventorySnapshot,
    ): ProfileRecord? {
        val blocked = record.transition != null || record.quarantine != null || record.activeMode == requested
        val targetChanged = targetSnapshot != target(record, requested, source.slots.size)
        val generation = record.nextGeneration()
        if (blocked || targetChanged || generation == null) {
            return null
        }

        val transition =
            ProfileTransition(
                generation = generation,
                source = record.activeMode,
                target = requested,
                phase = ProfileTransition.Phase.PREPARED,
                sourceSnapshot = source,
                targetSnapshot = targetSnapshot,
            )
        return record.copy(transition = transition)
    }

    fun complete(
        record: ProfileRecord,
        transition: ProfileTransition,
    ): ProfileRecord {
        val inactive = record.inactive - transition.target
        val withSource =
            if (transition.source == ProfileMode.SPECTATOR) {
                inactive
            } else {
                inactive + (transition.source to transition.sourceSnapshot)
            }

        return ProfileRecord(transition.target, transition.generation, withSource)
    }
}

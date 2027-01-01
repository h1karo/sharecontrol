// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.core.profiles

import ru.h1karo.sharecontrol.core.profiles.inventory.EffectSnapshot
import ru.h1karo.sharecontrol.core.profiles.inventory.InventorySnapshot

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

    /** The lookup binds the snapshot to the mode and record whose bytes the adapter validates. */
    fun findTarget(
        record: ProfileRecord,
        requested: ProfileMode,
        slots: Int,
    ): Target? = Target.find(record, requested, slots)

    class Target private constructor(
        internal val record: ProfileRecord,
        internal val mode: ProfileMode,
        val snapshot: InventorySnapshot,
    ) {
        companion object {
            internal fun find(
                record: ProfileRecord,
                requested: ProfileMode,
                slots: Int,
            ): Target? {
                val snapshot =
                    if (requested == ProfileMode.SPECTATOR) {
                        InventorySnapshot.empty(slots)
                    } else {
                        record.inactive[requested] ?: return null
                    }
                return Target(record, requested, snapshot)
            }
        }
    }

    sealed interface Preparation {
        data class Prepared(
            val record: ProfileRecord,
        ) : Preparation

        data object Blocked : Preparation

        data object TargetChanged : Preparation

        data object Exhausted : Preparation
    }

    fun prepare(
        record: ProfileRecord,
        target: Target,
        source: InventorySnapshot,
    ): Preparation {
        val blocked = record.transition != null || record.quarantine != null || record.activeMode == target.mode
        val changed = target.record !== record || target.snapshot.slots.size != source.slots.size
        val generation = record.nextGeneration()
        return when {
            blocked -> Preparation.Blocked
            changed -> Preparation.TargetChanged
            generation == null -> Preparation.Exhausted
            else -> prepared(target, source, generation)
        }
    }

    private fun prepared(
        target: Target,
        source: InventorySnapshot,
        generation: Long,
    ): Preparation.Prepared {
        val record = target.record
        val transition =
            ProfileTransition(
                generation = generation,
                source = record.activeMode,
                target = target.mode,
                phase = ProfileTransition.Phase.PREPARED,
                sourceSnapshot = source,
                targetSnapshot = target.snapshot,
            )
        return Preparation.Prepared(record.copy(transition = transition))
    }

    /** Only the confirmed APPLIED checkpoint can supply the next active generation. */
    fun complete(record: ProfileRecord): ProfileRecord {
        val transition = requireNotNull(record.transition)
        require(transition.phase == ProfileTransition.Phase.APPLIED && record.isValid())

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

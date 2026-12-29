// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.core.profiles

import ru.h1karo.sharecontrol.core.profiles.inventory.EffectSnapshot
import ru.h1karo.sharecontrol.core.profiles.inventory.InventorySnapshot
import java.util.Collections
import java.util.Objects

/** Owns ordered snapshots of the inactive profiles and saved effects, including on copy. */
class ProfileRecord private constructor(
    val activeMode: ProfileMode,
    val generation: Long,
    private val contents: Contents,
    val transition: ProfileTransition?,
    val quarantine: InventorySnapshot?,
) {
    constructor(
        activeMode: ProfileMode,
        generation: Long,
        inactive: Map<ProfileMode, InventorySnapshot>,
        transition: ProfileTransition? = null,
        quarantine: InventorySnapshot? = null,
        quarantineEffects: List<EffectSnapshot> = emptyList(),
    ) : this(activeMode, generation, Contents(inactive, quarantineEffects), transition, quarantine)

    val inactive: Map<ProfileMode, InventorySnapshot>
        get() = contents.inactive

    val quarantineEffects: List<EffectSnapshot>
        get() = contents.quarantineEffects

    /** Checked at storage boundaries so callers can still construct and inspect inconsistent records. */
    fun isValid(): Boolean {
        if (generation < 0 || inactive.keys != playableModes - activeMode) {
            return false
        }

        val validTransition = transition == null || hasValidTransition(transition)
        return validTransition && hasValidQuarantine() && hasConsistentSizes()
    }

    private fun hasValidTransition(pending: ProfileTransition): Boolean {
        if (pending.generation != nextGeneration() || pending.source != activeMode || quarantine != null) {
            return false
        }

        val validSource = pending.source != ProfileMode.SPECTATOR || !pending.sourceSnapshot.hasResources()
        return pending.source != pending.target && validSource && hasExpectedTarget(pending)
    }

    private fun hasExpectedTarget(pending: ProfileTransition): Boolean =
        when (pending.target) {
            ProfileMode.SPECTATOR -> !pending.targetSnapshot.hasResources()
            else -> inactive[pending.target] == pending.targetSnapshot
        }

    internal fun nextGeneration(): Long? = if (generation == Long.MAX_VALUE) null else generation + 1

    private fun hasValidQuarantine(): Boolean {
        val saved = quarantine ?: return quarantineEffects.isEmpty()
        val initialSpectator = activeMode == ProfileMode.SPECTATOR && generation == 0L && transition == null
        return initialSpectator && (saved.hasResources() || quarantineEffects.isNotEmpty())
    }

    private fun hasConsistentSizes(): Boolean {
        val first = inactive.values.first()
        val size = first.slots.size
        if (inactive.values.any { it.slots.size != size }) {
            return false
        }

        return when {
            transition != null -> transition.hasSize(size)
            quarantine != null -> quarantine.slots.size == size
            else -> true
        }
    }

    // Mirror every constructor field so copies also take ownership of replacement collections.
    @Suppress("LongParameterList")
    fun copy(
        activeMode: ProfileMode = this.activeMode,
        generation: Long = this.generation,
        inactive: Map<ProfileMode, InventorySnapshot> = this.inactive,
        transition: ProfileTransition? = this.transition,
        quarantine: InventorySnapshot? = this.quarantine,
        quarantineEffects: List<EffectSnapshot> = this.quarantineEffects,
    ): ProfileRecord =
        ProfileRecord(
            activeMode = activeMode,
            generation = generation,
            contents = contents.withSnapshots(inactive, quarantineEffects),
            transition = transition,
            quarantine = quarantine,
        )

    override fun equals(other: Any?): Boolean {
        if (other !is ProfileRecord || activeMode != other.activeMode || generation != other.generation) {
            return false
        }

        if (inactive != other.inactive || transition != other.transition) {
            return false
        }

        return quarantine == other.quarantine && quarantineEffects == other.quarantineEffects
    }

    override fun hashCode(): Int =
        Objects.hash(
            activeMode,
            generation,
            inactive,
            transition,
            quarantine,
            quarantineEffects,
        )

    private class Contents(
        inactive: Map<ProfileMode, InventorySnapshot>,
        quarantineEffects: List<EffectSnapshot>,
        previous: Contents? = null,
    ) {
        val inactive: Map<ProfileMode, InventorySnapshot> =
            if (inactive === previous?.inactive) inactive else Collections.unmodifiableMap(LinkedHashMap(inactive))

        val quarantineEffects: List<EffectSnapshot> =
            if (quarantineEffects === previous?.quarantineEffects) {
                quarantineEffects
            } else {
                Collections.unmodifiableList(ArrayList(quarantineEffects))
            }

        fun withSnapshots(
            inactive: Map<ProfileMode, InventorySnapshot>,
            effects: List<EffectSnapshot>,
        ): Contents =
            if (inactive === this.inactive && effects === quarantineEffects) {
                this
            } else {
                Contents(inactive, effects, previous = this)
            }
    }

    companion object {
        val playableModes: Set<ProfileMode> =
            Collections.unmodifiableSet(linkedSetOf(ProfileMode.SURVIVAL, ProfileMode.CREATIVE, ProfileMode.ADVENTURE))
    }
}

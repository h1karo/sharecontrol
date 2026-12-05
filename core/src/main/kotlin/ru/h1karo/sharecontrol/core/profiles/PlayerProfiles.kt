// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.core.profiles

import ru.h1karo.sharecontrol.core.context.PlayerMode
import java.util.UUID

typealias ProfileMode = PlayerMode

/** Encoded item data in the owning platform's item format. */
class ItemData(
    bytes: ByteArray,
) {
    private val data = bytes.copyOf()

    fun bytes(): ByteArray = data.copyOf()

    override fun equals(other: Any?): Boolean = other is ItemData && data.contentEquals(other.data)

    override fun hashCode(): Int = data.contentHashCode()
}

data class InventorySnapshot(
    val slots: List<ItemData?>,
    val selectedSlot: Int,
    val level: Int,
    val progress: Float,
    val totalExperience: Int,
) {
    fun hasResources(): Boolean = slots.any { it != null } || hasExperience()

    private fun hasExperience(): Boolean = level != 0 || progress != 0f || totalExperience != 0

    companion object {
        fun empty(size: Int): InventorySnapshot = InventorySnapshot(List(size) { null }, 0, 0, 0f, 0)
    }
}

data class EffectSnapshot(
    val key: String,
    val duration: Int,
    val amplifier: Int,
    val ambient: Boolean,
    val particles: Boolean,
    val icon: Boolean,
)

enum class TransitionPhase {
    PREPARED,
    APPLIED,
}

data class ProfileTransition(
    val generation: Long,
    val source: ProfileMode,
    val target: ProfileMode,
    val phase: TransitionPhase,
    val sourceSnapshot: InventorySnapshot,
    val targetSnapshot: InventorySnapshot,
)

data class ProfileRecord(
    val activeMode: ProfileMode,
    val generation: Long,
    val inactive: Map<ProfileMode, InventorySnapshot>,
    val transition: ProfileTransition? = null,
    val quarantine: InventorySnapshot? = null,
    val quarantineEffects: List<EffectSnapshot> = emptyList(),
)

sealed interface ProfileRead {
    data object Missing : ProfileRead

    data class Valid(
        val record: ProfileRecord,
    ) : ProfileRead

    data object Unavailable : ProfileRead

    data object Corrupt : ProfileRead

    data object Unsupported : ProfileRead

    data object Quarantined : ProfileRead
}

enum class ProfileWrite {
    WRITTEN,
    UNAVAILABLE,
    CORRUPT,
    UNSUPPORTED,
}

/** Accesses the owning platform's player save on the player event thread. */
interface PlayerProfiles {
    fun read(playerId: UUID): ProfileRead

    /** Publishes one complete record and requests a player save at the transition boundary. */
    fun write(
        playerId: UUID,
        record: ProfileRecord,
    ): ProfileWrite

    /** Persists a recovery marker while preserving the original profile record. */
    fun quarantine(playerId: UUID): ProfileWrite
}

data class ProfileState(
    val activeMode: ProfileMode?,
    val usableProfile: Boolean,
    val pendingOrQuarantined: Boolean,
)

/** Read-only view for resource mutations on the player event thread. */
fun interface ProfileAccess {
    fun state(playerId: UUID): ProfileState
}

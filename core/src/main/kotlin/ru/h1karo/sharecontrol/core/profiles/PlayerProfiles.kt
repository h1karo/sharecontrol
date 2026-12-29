// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.core.profiles

import java.util.UUID

/** Accesses the owning platform's player save on the player event thread. */
interface PlayerProfiles {
    /** Missing permits bootstrap. All other non-valid results keep the saved data protected. */
    fun read(playerId: UUID): Read

    /** Publishes one complete record and requests a player save at the transition boundary. */
    fun write(
        playerId: UUID,
        record: ProfileRecord,
    ): Write

    /** Persists a recovery marker while preserving the original profile record. */
    fun quarantine(playerId: UUID): Write

    sealed interface Read {
        data object Missing : Read

        data class Valid(
            val record: ProfileRecord,
        ) : Read

        data object Unavailable : Read

        data object Corrupt : Read

        data object Unsupported : Read

        data object Quarantined : Read
    }

    enum class Write {
        WRITTEN,
        UNAVAILABLE,
        CORRUPT,
        UNSUPPORTED,
    }
}

// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.core.profiles

import java.util.UUID

/** Accesses the owning platform's player save on the player event thread. */
interface PlayerProfiles {
    /** Missing permits bootstrap. All other non-valid results keep the saved data protected. */
    fun read(playerId: UUID): Read

    /**
     * Return only after the primary player save contains the complete encoded record.
     * On failure restore the validated prior value in memory only while the attempt still owns the bytes.
     * Disk state remains uncertain. Neither a backup nor a normal save request return proves persistence.
     * @throws SaveException if the record cannot be admitted, written or confirmed.
     */
    fun write(
        playerId: UUID,
        record: ProfileRecord,
    )

    /**
     * Confirm the recovery marker in the primary save without replacing the original profile.
     * The same conditional rollback applies as for [write]. Reconfirm even an existing marker.
     * @throws SaveException if the marker cannot be admitted, written or confirmed.
     */
    fun quarantine(playerId: UUID)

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

    /** A failed restore is suppressed on this attempt, never on a reusable provider exception. */
    class SaveException(
        val reason: Reason,
        cause: Exception? = null,
    ) : IllegalStateException("Profile checkpoint failed ($reason)", cause) {
        enum class Reason {
            UNAVAILABLE,
            CORRUPT,
            UNSUPPORTED,
            CHANGED,
            UNCONFIRMED,
        }
    }
}

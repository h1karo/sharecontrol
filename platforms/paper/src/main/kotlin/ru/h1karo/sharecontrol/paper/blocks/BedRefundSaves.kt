// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks

import org.bukkit.NamespacedKey
import org.bukkit.entity.Player
import org.bukkit.persistence.PersistentDataType
import ru.h1karo.sharecontrol.paper.storage.profiles.PlayerFiles
import ru.h1karo.sharecontrol.paper.storage.profiles.PlayerStorageDiagnostics
import ru.h1karo.sharecontrol.paper.storage.profiles.SavedPlayerEvidence
import java.util.UUID

/** Reads primary checkpoints for both debit verification and receipt reconciliation. */
internal class BedRefundSaves(
    private val files: PlayerFiles,
    private val diagnostics: PlayerStorageDiagnostics,
) {
    private var collectFailure: ((UUID, Exception) -> Unit)? = null

    /** Logging handlers may reenter the plugin. Finish even nested inventory work before notifying them. */
    fun <T> withDeferredDiagnostics(action: () -> T): T {
        if (collectFailure != null) {
            return action()
        }

        val failures = mutableListOf<Pair<UUID, Exception>>()
        collectFailure = { id, failure -> failures.add(id to failure) }
        return try {
            action()
        } finally {
            collectFailure = null
            for ((id, failure) in failures) {
                diagnostics.report("verify the primary player save", id, failure)
            }
        }
    }

    fun read(id: UUID): SavedPlayerEvidence {
        val collect = checkNotNull(collectFailure) { "Read refund saves inside withDeferredDiagnostics" }
        val snapshot = files.readPrimary(id)
        snapshot.failure?.let { collect(id, it) }
        return snapshot
    }

    /** Keep world evidence until the primary file confirms removal. Restore the debit on failure. */
    @Suppress("TooGenericExceptionCaught")
    fun retireDebit(
        player: Player,
        key: NamespacedKey,
        bytes: ByteArray,
    ) {
        val data = player.persistentDataContainer
        data.remove(key)
        try {
            player.saveData()
            val snapshot = files.readPrimary(player.uniqueId)
            if (snapshot.marker(key) != SavedPlayerEvidence.SavedMarker.Missing) {
                throw IllegalStateException("Cannot confirm retirement of a completed placement", snapshot.failure)
            }
        } catch (failure: Throwable) {
            val diagnostic =
                try {
                    if (!data.has(key)) {
                        data.set(key, PersistentDataType.BYTE_ARRAY, bytes)
                    }

                    failure
                } catch (rollback: RuntimeException) {
                    retirementFailure(failure, rollback)
                }

            throw diagnostic
        }
    }

    private fun retirementFailure(
        failure: Throwable,
        rollback: RuntimeException,
    ): Throwable {
        if (failure !is RuntimeException) {
            failure.addSuppressed(rollback)
            return failure
        }

        val diagnostic = IllegalStateException("Restoring a bed debit also failed", failure)
        if (rollback !== failure) {
            diagnostic.addSuppressed(rollback)
        }

        return diagnostic
    }
}

// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks.beds.refunds.storage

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
    private var active: Reads? = null

    /** Share diagnostics across nested calls. Handlers may reenter after the outer inventory operation. */
    fun <T> withDeferredDiagnostics(action: (Reads) -> T): T {
        val nested = active
        if (nested != null) {
            return action(nested)
        }

        val reports = mutableListOf<() -> Unit>()
        val reads = Reads(files, diagnostics) { reports.add(it) }
        active = reads
        return try {
            action(reads)
        } finally {
            active = null
            for (report in reports) {
                report()
            }
        }
    }

    class Reads(
        private val files: PlayerFiles,
        private val diagnostics: PlayerStorageDiagnostics,
        private val collect: (() -> Unit) -> Unit,
    ) {
        /** Credit confirmation owns any failure until the slot and receipt have been restored. */
        fun readPrimary(id: UUID): SavedPlayerEvidence = files.readPrimary(id)

        fun readAndCollectFailure(id: UUID): SavedPlayerEvidence {
            val snapshot = readPrimary(id)
            snapshot.failure?.let { failure -> recordFailure(id, failure) }
            return snapshot
        }

        fun recordFailure(
            id: UUID,
            failure: Exception,
            rollback: RuntimeException? = null,
            operation: String = "verify the primary player save",
        ) {
            if (rollback == null) {
                collect { diagnostics.report(operation, id, failure) }
                return
            }

            val diagnostic =
                if (rollback === failure) {
                    failure
                } else {
                    IllegalStateException("Bed credit checkpoint failed", failure).apply { addSuppressed(rollback) }
                }
            val recovery = "$operation and restore the inventory slot or receipt"
            collect { diagnostics.report(recovery, id, diagnostic) }
        }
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

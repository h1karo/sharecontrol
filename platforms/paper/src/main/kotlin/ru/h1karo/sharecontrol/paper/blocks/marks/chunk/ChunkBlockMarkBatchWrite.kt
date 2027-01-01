// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks.marks.chunk

import org.bukkit.NamespacedKey
import org.bukkit.persistence.PersistentDataContainer
import org.bukkit.persistence.PersistentDataType
import ru.h1karo.sharecontrol.core.blocks.BlockPosition
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMark
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatchRejection
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatchWriteException
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatchWriteException.Guarantee
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatchWriteResult

/** One synchronous attempt on a loaded chunk. No callbacks or logging between PDC mutations and verification. */
internal class ChunkBlockMarkBatchWrite(
    private val getContainer: () -> PersistentDataContainer,
) {
    class Entry(
        val key: NamespacedKey,
        val previous: ChunkMarkData.StoredRecord.Available?,
        val replacement: BlockMark?,
    )

    @Suppress("TooGenericExceptionCaught")
    @Throws(BlockMarkBatchWriteException::class)
    fun write(entries: Map<BlockPosition, Entry>): BlockMarkBatchWriteResult {
        val staged: List<Slot>
        val container: PersistentDataContainer
        try {
            staged = entries.map { (position, entry) -> Slot(position, entry) }
            container = getContainer()
            for (slot in staged) {
                if (!slot.matches(container, slot.before)) {
                    return BlockMarkBatchWriteResult.Rejected(BlockMarkBatchRejection.CONFLICTING_MARK)
                }
            }
        } catch (failure: RuntimeException) {
            throw BlockMarkBatchWriteException(Guarantee.UNCHANGED, failure)
        }

        return apply(container, staged)
    }

    @Suppress("TooGenericExceptionCaught")
    private fun apply(
        container: PersistentDataContainer,
        staged: List<Slot>,
    ): BlockMarkBatchWriteResult {
        val attempted = mutableListOf<Slot>()
        try {
            for (slot in staged) {
                if (slot.changed) {
                    check(slot.matches(container, slot.before)) { "Mark changed before write at ${slot.position}" }
                    attempted += slot
                    slot.store(container, slot.after)
                }
            }

            for (slot in staged) {
                check(slot.matches(container, slot.after)) { "Unconfirmed mark at ${slot.position}" }
            }
        } catch (failure: RuntimeException) {
            if (attempted.isEmpty()) {
                throw BlockMarkBatchWriteException(Guarantee.UNCHANGED, failure)
            }

            throw compensate(container, staged, attempted, failure)
        }

        return if (attempted.isEmpty()) BlockMarkBatchWriteResult.Unchanged else BlockMarkBatchWriteResult.Applied
    }

    private fun compensate(
        container: PersistentDataContainer,
        staged: List<Slot>,
        attempted: List<Slot>,
        failure: RuntimeException,
    ): BlockMarkBatchWriteException {
        val errors = mutableListOf<RuntimeException>()
        val outstanding = attempted.asReversed().toMutableList()
        restore(container, outstanding, errors)
        val confirmed = verifyOriginals(container, staged, errors)
        val guarantee = if (confirmed) Guarantee.RESTORED else Guarantee.UNCONFIRMED
        val recovery = if (confirmed) null else Retry(staged, outstanding)
        val result = BlockMarkBatchWriteException(guarantee, failure, recovery)
        errors.forEach(result::addSuppressed)
        return result
    }

    @Suppress("TooGenericExceptionCaught")
    private fun restore(
        container: PersistentDataContainer,
        outstanding: List<Slot>,
        errors: MutableList<RuntimeException>,
    ) {
        for (slot in outstanding) {
            try {
                if (slot.matches(container, slot.after)) {
                    slot.store(container, slot.before)
                    slot.restorationReturned = true
                } else {
                    slot.retired = true
                }
            } catch (failure: RuntimeException) {
                errors += failure
            }
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private fun verifyOriginals(
        container: PersistentDataContainer,
        slots: List<Slot>,
        errors: MutableList<RuntimeException>,
    ): Boolean {
        var confirmed = true
        for (slot in slots) {
            try {
                if (slot.matches(container, slot.before)) {
                    slot.retired = true
                } else {
                    slot.reportMismatch(errors)
                    confirmed = false
                }
            } catch (failure: RuntimeException) {
                errors += failure
                confirmed = false
            } finally {
                slot.restorationReturned = false
            }
        }

        return confirmed
    }

    private inner class Retry(
        private val staged: List<Slot>,
        private val outstanding: MutableList<Slot>,
    ) : BlockMarkBatchWriteException.Recovery {
        @Suppress("TooGenericExceptionCaught")
        override fun retry(owned: Set<BlockPosition>) {
            outstanding.removeAll { it.retired || it.position !in owned }
            val container =
                try {
                    getContainer()
                } catch (failure: RuntimeException) {
                    throw BlockMarkBatchWriteException(Guarantee.UNCONFIRMED, failure, this)
                }

            val errors = mutableListOf<RuntimeException>()
            restore(container, outstanding, errors)
            val confirmed = verifyOriginals(container, staged, errors)
            if (!confirmed || errors.isNotEmpty()) {
                val guarantee = if (confirmed) Guarantee.RESTORED else Guarantee.UNCONFIRMED
                val cause = errors.firstOrNull() ?: IllegalStateException("Original mark batch no longer matches")
                val failure = BlockMarkBatchWriteException(guarantee, cause, this)
                errors.drop(1).forEach(failure::addSuppressed)
                throw failure
            }
        }
    }

    private class Slot(
        val position: BlockPosition,
        entry: Entry,
    ) {
        var retired = false
        var restorationReturned = false
        private val key = entry.key
        val before = entry.previous?.encoded?.copyOf()
        val changed = entry.previous?.mark != entry.replacement
        val after = if (changed) entry.replacement?.let(BlockMarkCodec::encode) else before

        fun reportMismatch(errors: MutableList<RuntimeException>) {
            if (restorationReturned) {
                errors += IllegalStateException("Unconfirmed compensation at $position")
            }
        }

        fun matches(
            container: PersistentDataContainer,
            expected: ByteArray?,
        ): Boolean {
            if (!container.has(key)) {
                return expected == null
            }

            val bytes =
                checkNotNull(container.get(key, PersistentDataType.BYTE_ARRAY)) { "Unreadable mark at $position" }
            return bytes.contentEquals(expected)
        }

        fun store(
            container: PersistentDataContainer,
            bytes: ByteArray?,
        ) {
            if (bytes == null) {
                container.remove(key)
            } else {
                container.set(key, PersistentDataType.BYTE_ARRAY, bytes.copyOf())
            }
        }
    }
}

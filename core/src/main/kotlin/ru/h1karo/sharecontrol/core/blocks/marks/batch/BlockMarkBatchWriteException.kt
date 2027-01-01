// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.core.blocks.marks.batch

import ru.h1karo.sharecontrol.core.blocks.BlockPosition

/**
 * One failed attempt. Recovery failures are suppressed here, never on a provider-owned cause.
 * UNCHANGED made no live write. RESTORED verified every original after attempting a write.
 * UNCONFIRMED proves neither the original nor the requested state.
 */
class BlockMarkBatchWriteException(
    val guarantee: Guarantee,
    cause: Throwable,
    val recovery: Recovery? = null,
) : RuntimeException("Block mark batch failed ($guarantee)", cause) {
    enum class Guarantee { UNCHANGED, RESTORED, UNCONFIRMED }

    /** Only while the caller still reserves the positions on the server thread. */
    fun interface Recovery {
        /**
         * Compensate only outstanding writes at still-owned positions and verify the whole original batch.
         * @throws BlockMarkBatchWriteException if a provider fails or any original cannot be confirmed.
         */
        @Throws(BlockMarkBatchWriteException::class)
        fun retry(owned: Set<BlockPosition>)
    }
}

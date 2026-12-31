// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks.marks.chunk

import org.bukkit.NamespacedKey
import org.bukkit.persistence.PersistentDataContainer
import org.bukkit.persistence.PersistentDataType
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMark
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarkUnavailableException
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatchWriteResult
import java.io.IOException

internal fun writeChunkMarkBatch(
    container: PersistentDataContainer,
    changes: Map<NamespacedKey, BlockMark?>,
): BlockMarkBatchWriteResult {
    val original = container.serializeToBytes()
    val staged = container.adapterContext.newPersistentDataContainer()
    staged.readFromBytes(original, true)
    for ((key, mark) in changes) {
        if (mark == null) {
            staged.remove(key)
        } else {
            staged.set(key, PersistentDataType.BYTE_ARRAY, BlockMarkCodec.encode(mark))
        }
    }

    val replacement = staged.serializeToBytes()
    // Paper clears the target before reading with clear=true. Decode on detached data first.
    staged.readFromBytes(replacement, true)
    return replaceContainer(container, replacement, original)
}

@Suppress("TooGenericExceptionCaught")
private fun replaceContainer(
    container: PersistentDataContainer,
    replacement: ByteArray,
    original: ByteArray,
): BlockMarkBatchWriteResult =
    try {
        container.readFromBytes(replacement, true)
        BlockMarkBatchWriteResult.Applied
    } catch (failure: IOException) {
        restoreContainer(container, original, failure)
    } catch (failure: RuntimeException) {
        restoreContainer(container, original, failure)
    }

@Suppress("TooGenericExceptionCaught")
private fun restoreContainer(
    container: PersistentDataContainer,
    original: ByteArray,
    failure: Exception,
): Nothing {
    val unavailable = BlockMarkUnavailableException(failure)
    try {
        container.readFromBytes(original, true)
    } catch (recovery: IOException) {
        unavailable.addSuppressed(recovery)
    } catch (recovery: RuntimeException) {
        unavailable.addSuppressed(recovery)
    }

    throw unavailable
}

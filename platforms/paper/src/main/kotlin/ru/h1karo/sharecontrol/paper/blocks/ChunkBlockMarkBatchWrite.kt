// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks

import org.bukkit.NamespacedKey
import org.bukkit.persistence.PersistentDataContainer
import org.bukkit.persistence.PersistentDataType
import ru.h1karo.sharecontrol.core.blocks.BlockMark
import ru.h1karo.sharecontrol.core.blocks.BlockMarkBatchRejection
import ru.h1karo.sharecontrol.core.blocks.BlockMarkBatchWriteResult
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

private fun replaceContainer(
    container: PersistentDataContainer,
    replacement: ByteArray,
    original: ByteArray,
): BlockMarkBatchWriteResult =
    try {
        container.readFromBytes(replacement, true)
        BlockMarkBatchWriteResult.Applied
    } catch (_: IOException) {
        restoreContainer(container, original)
    } catch (_: RuntimeException) {
        restoreContainer(container, original)
    }

private fun restoreContainer(
    container: PersistentDataContainer,
    original: ByteArray,
): BlockMarkBatchWriteResult {
    container.readFromBytes(original, true)
    return BlockMarkBatchWriteResult.Rejected(BlockMarkBatchRejection.UNAVAILABLE)
}

// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks

import ru.h1karo.sharecontrol.core.blocks.marks.BlockMark
import ru.h1karo.sharecontrol.core.blocks.marks.BlockPosition
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatchChange
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatchSnapshot
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatches
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatches.BlockMarkBatchReadResult
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatches.BlockMarkBatchWriteResult
import ru.h1karo.sharecontrol.core.context.WorldId
import ru.h1karo.sharecontrol.paper.blocks.marks.chunk.BlockMarkCodec
import ru.h1karo.sharecontrol.paper.blocks.position.ChunkPosition
import ru.h1karo.sharecontrol.paper.blocks.position.chunkPosition
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.util.UUID
import java.util.zip.CRC32

internal data class MovementState(
    val data: String,
    val mark: BlockMark?,
)

internal data class MovementIntent(
    val before: Map<BlockPosition, MovementState>,
    val after: Map<BlockPosition, MovementState>,
) {
    // A one-tick pulse can retract the actuator before the pushed blocks finish animating.
    // The complete payload must still match exactly, including all overlapping positions.
    private val extendedHead = after.entries.singleOrNull { it.value.data.startsWith("minecraft:piston_head[") }?.key
    private val extendedBase = after.entries.singleOrNull { it.value.isExtendedBase() }?.key

    private fun MovementState.isExtendedBase(): Boolean {
        val type = data.substringBefore('[')
        val piston = type == "minecraft:piston" || type == "minecraft:sticky_piston"
        return piston && "extended=true" in data
    }

    fun extends(
        base: BlockPosition,
        head: BlockPosition,
    ): Boolean = base == extendedBase && head == extendedHead

    private fun matchesResult(live: Map<BlockPosition, String>): Boolean {
        val expected = after.mapValues { it.value.data }
        if (live == expected) {
            return true
        }

        return if (extendedBase != null && extendedHead != null) {
            val retracted = before.getValue(extendedBase).data
            live == expected + (extendedBase to retracted) + (extendedHead to "minecraft:air")
        } else {
            false
        }
    }

    /** A replay after the batch succeeded but before journal removal needs no second write. */
    fun settle(
        batches: BlockMarkBatches,
        live: Map<BlockPosition, String>,
    ): Boolean {
        val read = batches.readBatch(before.keys.toList()) as? BlockMarkBatchReadResult.Available ?: return false
        val current = read.snapshot
        val original = before.mapValues { it.value.mark }
        return when {
            !current.canWrite -> false
            live == before.mapValues { it.value.data } -> current.marks == original
            !matchesResult(live) -> false
            current.marks == after.mapValues { it.value.mark } -> true
            current.marks != original -> false
            else -> commit(batches, current, live)
        }
    }

    private fun commit(
        batches: BlockMarkBatches,
        current: BlockMarkBatchSnapshot,
        live: Map<BlockPosition, String>,
    ): Boolean {
        val changes =
            after.mapValues { (position, state) ->
                val data = live.getValue(position)
                val key = data.substringBefore('[').removePrefix("minecraft:")
                BlockMarkBatchChange(key, state.mark)
            }
        return batches.writeBatch(current, changes) !is BlockMarkBatchWriteResult.Rejected
    }
}

/** Bind both snapshots to one world and chunk. A damaged or newer intent must never authorize a write. */
internal object MovementCodec {
    private const val VERSION = 1
    private const val MAX_POSITIONS = 64
    private const val MAX_BYTES = 131072

    fun encode(intent: MovementIntent): ByteArray {
        val output = ByteArrayOutputStream()
        val first = intent.before.keys.first()
        val world = first.world.value
        DataOutputStream(output).use { data ->
            data.writeInt(VERSION)
            data.writeLong(world.mostSignificantBits)
            data.writeLong(world.leastSignificantBits)
            data.writeInt(intent.before.size)
            for ((position, state) in intent.before) {
                data.writeInt(position.x)
                data.writeInt(position.y)
                data.writeInt(position.z)
                data.writeState(state)
                data.writeState(intent.after.getValue(position))
            }

            data.writeLong(checksum(output.toByteArray()))
        }

        return output.toByteArray()
    }

    fun decode(
        bytes: ByteArray,
        chunk: ChunkPosition,
        heights: IntRange,
    ): MovementIntent? =
        try {
            require(bytes.size in Long.SIZE_BYTES..MAX_BYTES)
            val checksum = checksum(bytes.copyOf(bytes.size - Long.SIZE_BYTES))
            DataInputStream(ByteArrayInputStream(bytes)).use { data ->
                require(data.readInt() == VERSION)
                val world = WorldId(UUID(data.readLong(), data.readLong()))
                val count = data.readInt()
                require(count in 1..MAX_POSITIONS)
                val before = mutableMapOf<BlockPosition, MovementState>()
                val after = mutableMapOf<BlockPosition, MovementState>()
                repeat(count) {
                    val position = BlockPosition(world, data.readInt(), data.readInt(), data.readInt())
                    require(chunkPosition(position) == chunk && position.y in heights && position !in before)
                    before[position] = data.readState()
                    after[position] = data.readState()
                }

                require(data.readLong() == checksum && data.available() == 0)
                MovementIntent(before, after)
            }
        } catch (_: IOException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }

    private fun checksum(bytes: ByteArray): Long = CRC32().apply { update(bytes) }.value

    private fun DataOutputStream.writeState(state: MovementState) {
        writeUTF(state.data)
        val bytes = state.mark?.let(BlockMarkCodec::encode) ?: byteArrayOf()
        writeShort(bytes.size)
        write(bytes)
    }

    private fun DataInputStream.readState(): MovementState {
        val data = readUTF()
        val size = readUnsignedShort()
        if (size == 0) {
            return MovementState(data, null)
        }

        val result = BlockMarkCodec.decode(readNBytes(size))
        require(result is BlockMarkCodec.DecodeResult.Decoded)
        return MovementState(data, result.mark)
    }
}

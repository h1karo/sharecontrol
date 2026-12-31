// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks.movement.journal

import ru.h1karo.sharecontrol.core.blocks.marks.BlockPosition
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
                val before = mutableMapOf<BlockPosition, MovementIntent.State>()
                val after = mutableMapOf<BlockPosition, MovementIntent.State>()
                repeat(count) {
                    val position = data.readPosition(world)
                    require(chunkPosition(position) == chunk && position.y in heights && position !in before)
                    before[position] = data.readState()
                    after[position] = data.readState()
                }

                require(data.readLong() == checksum && data.available() == 0)
                MovementIntent(before = before, after = after)
            }
        } catch (_: IOException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }

    private fun DataInputStream.readPosition(world: WorldId): BlockPosition =
        BlockPosition(world, x = readInt(), y = readInt(), z = readInt())

    private fun checksum(bytes: ByteArray): Long = CRC32().apply { update(bytes) }.value

    private fun DataOutputStream.writeState(state: MovementIntent.State) {
        writeUTF(state.data)
        val bytes = state.mark?.let(BlockMarkCodec::encode) ?: byteArrayOf()
        writeShort(bytes.size)
        write(bytes)
    }

    private fun DataInputStream.readState(): MovementIntent.State {
        val data = readUTF()
        val size = readUnsignedShort()
        if (size == 0) {
            return MovementIntent.State(data, null)
        }

        val result = BlockMarkCodec.decode(readNBytes(size))
        require(result is BlockMarkCodec.DecodeResult.Decoded)
        return MovementIntent.State(data, result.mark)
    }
}

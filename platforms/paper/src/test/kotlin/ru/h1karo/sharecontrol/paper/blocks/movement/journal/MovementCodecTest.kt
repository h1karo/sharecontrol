// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks.movement.journal

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import ru.h1karo.sharecontrol.core.blocks.BlockPosition
import ru.h1karo.sharecontrol.core.blocks.marks.BlockAttribution
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMark
import ru.h1karo.sharecontrol.core.context.WorldId
import ru.h1karo.sharecontrol.paper.blocks.position.chunkPosition
import java.nio.ByteBuffer
import java.util.HexFormat
import java.util.UUID
import java.util.zip.CRC32

internal class MovementCodecTest {
    private val source = BlockPosition(WorldId(UUID(0, 1)), x = -2, y = 10, z = 2)
    private val target = source.copy(x = -1)
    private val mark = BlockMark("stone", BlockAttribution(UUID(0, 2)), UUID(0, 3))
    private val stone = MovementIntent.State("minecraft:stone", mark)
    private val empty = MovementIntent.State("minecraft:air", null)
    private val head = MovementIntent.State("minecraft:piston_head[facing=east,short=false,type=normal]", null)
    private val intent =
        MovementIntent(
            before = mapOf(source to stone, target to empty),
            after = mapOf(source to head, target to stone),
        )

    @Test
    fun journalRejectsChangedBytesUnknownVersionAndWrongChunk() {
        val chunk = chunkPosition(source)
        val heights = -64..319
        val bytes = MovementCodec.encode(intent)
        assertEquals(intent, MovementCodec.decode(bytes, chunk, heights))
        assertNull(MovementCodec.decode(bytes, chunk.copy(z = 1), heights))
        assertNull(MovementCodec.decode(bytes, chunk, -64..0))
        assertNull(MovementCodec.decode(bytes.copyOf(bytes.size - 1), chunk, heights))
        assertNull(MovementCodec.decode(bytes + 0.toByte(), chunk, heights))
        bytes[3] = 2
        assertNull(MovementCodec.decode(bytes, chunk, heights))
        bytes[3] = 1
        bytes[bytes.lastIndex] = bytes.last().inc()
        assertNull(MovementCodec.decode(bytes, chunk, heights))
    }

    // Independent v1 record with a negative source X and a revision-bearing mark on both sides.
    @Test
    fun recoverV1AndRejectInvalidGeometryEvenWithAValidChecksum() {
        val hex =
            "000000010000000000000000000000000000000100000002fffffffe0000000a00000002000f6d69" +
                "6e6563726166743a73746f6e65002f5343424d00000002000573746f6e6500000000000000000000" +
                "00000000000200000000000000000000000000000003003a6d696e6563726166743a706973746f6e" +
                "5f686561645b666163696e673d656173742c73686f72743d66616c73652c747970653d6e6f726d61" +
                "6c5d0000ffffffff0000000a00000002000d6d696e6563726166743a6169720000000f6d696e6563" +
                "726166743a73746f6e65002f5343424d00000002000573746f6e6500000000000000000000000000" +
                "0000020000000000000000000000000000000300000000c9996b01"
        val bytes = HexFormat.of().parseHex(hex)
        val chunk = chunkPosition(source)
        assertEquals(intent, MovementCodec.decode(bytes, chunk, -64..319))
        assertArrayEquals(bytes, MovementCodec.encode(intent))

        // Version, empty and oversized counts, duplicate source and destination.
        for ((offset, value) in listOf(0 to 2, 20 to 0, 20 to 65, 164 to -2)) {
            val invalid = bytes.copyOf()
            val buffer = ByteBuffer.wrap(invalid)
            buffer.putInt(offset, value)
            val end = invalid.size - Long.SIZE_BYTES
            val checksum = CRC32()
            checksum.update(invalid, 0, end)
            buffer.putLong(end, checksum.value)
            assertNull(MovementCodec.decode(invalid, chunk, -64..319))
        }
    }
}

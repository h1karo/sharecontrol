// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks.marks.chunk

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Test
import ru.h1karo.sharecontrol.core.blocks.marks.BlockAttribution
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMark
import java.util.UUID

internal class BlockMarkCodecTest {
    @Test
    fun encodesTheVersionOneRecordFormatAndRoundTrips() {
        val playerId = UUID.fromString("00112233-4455-6677-8899-aabbccddeeff")
        val mark = BlockMark("stone", BlockAttribution(playerId))

        val encoded = BlockMarkCodec.encode(mark)
        val expectedBytes =
            byteArrayOf(
                0x53,
                0x43,
                0x42,
                0x4d,
                0x00,
                0x00,
                0x00,
                0x01,
                0x00,
                0x05,
                0x73,
                0x74,
                0x6f,
                0x6e,
                0x65,
                0x00,
                0x11,
                0x22,
                0x33,
                0x44,
                0x55,
                0x66,
                0x77,
                0x88.toByte(),
                0x99.toByte(),
                0xaa.toByte(),
                0xbb.toByte(),
                0xcc.toByte(),
                0xdd.toByte(),
                0xee.toByte(),
                0xff.toByte(),
            )

        assertArrayEquals(expectedBytes, encoded)
        assertEquals(BlockMarkCodec.DecodeResult.Decoded(mark), BlockMarkCodec.decode(expectedBytes))
    }

    @Test
    fun encodesTheRevisionInVersionTwoAndRoundTrips() {
        val playerId = UUID.fromString("00112233-4455-6677-8899-aabbccddeeff")
        val revision = UUID.fromString("00000000-0000-0000-0000-000000000001")
        val mark = BlockMark("stone", BlockAttribution(playerId), revision)

        val legacyBytes = "5343424d00000001000573746f6e6500112233445566778899aabbccddeeff".hexToByteArray()
        val expectedBytes = legacyBytes.also { it[7] = 2 } + ByteArray(16).also { it[15] = 1 }
        val encoded = BlockMarkCodec.encode(mark)

        assertArrayEquals(expectedBytes, encoded)
        assertEquals(BlockMarkCodec.DecodeResult.Decoded(mark), BlockMarkCodec.decode(expectedBytes))
        assertEquals(BlockMarkCodec.DecodeResult.Malformed, BlockMarkCodec.decode(encoded.copyOf(encoded.size - 1)))
    }

    @Test
    fun preservesUnknownVersionsAsUnsupported() {
        val encoded = BlockMarkCodec.encode(BlockMark("minecraft:stone", BlockAttribution(UUID.randomUUID())))
        encoded[7] = 3

        assertEquals(BlockMarkCodec.DecodeResult.UnsupportedVersion, BlockMarkCodec.decode(encoded))
    }

    @Test
    fun supportsMaterialKeysOutsideTheCurrentCreativeAllowlist() {
        val mark = BlockMark("minecraft:calcite", BlockAttribution(UUID.randomUUID()))

        assertEquals(BlockMarkCodec.DecodeResult.Decoded(mark), BlockMarkCodec.decode(BlockMarkCodec.encode(mark)))
    }

    @Test
    fun rejectsNonAsciiMaterialKeysAndBrokenUtf8WithCorrectFieldLengths() {
        val header = "5343424d000000010002".hexToByteArray()
        for (key in listOf("c3a9", "e282", "c328")) {
            val encoded = header + key.hexToByteArray() + ByteArray(16)
            assertEquals(BlockMarkCodec.DecodeResult.Malformed, BlockMarkCodec.decode(encoded))
        }
    }

    @Test
    fun rejectsMalformedRecordsAndTrailingBytes() {
        val valid = BlockMarkCodec.encode(BlockMark("stone", BlockAttribution(UUID.randomUUID())))
        val malformed = valid.copyOf().also { it[10] = 0xff.toByte() }

        assertInstanceOf(BlockMarkCodec.DecodeResult.Malformed::class.java, BlockMarkCodec.decode(byteArrayOf(1, 2)))
        assertEquals(BlockMarkCodec.DecodeResult.Malformed, BlockMarkCodec.decode(valid + byteArrayOf(0)))
        assertEquals(BlockMarkCodec.DecodeResult.Malformed, BlockMarkCodec.decode(malformed))
    }
}

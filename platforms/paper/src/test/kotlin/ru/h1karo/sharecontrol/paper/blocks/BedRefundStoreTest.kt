// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import ru.h1karo.sharecontrol.core.context.PlayerMode
import ru.h1karo.sharecontrol.core.profiles.ItemData
import java.nio.file.Files
import java.nio.file.Path
import java.util.HexFormat
import java.util.UUID
import java.util.logging.Logger

internal class BedRefundStoreTest {
    private val refund =
        PendingBedRefund(
            id = UUID.fromString("ba740c4e-bf6b-465f-94b0-dff7d28cacc8"),
            playerId = UUID.fromString("36a80079-18c7-439d-b06f-9d79ca220a2f"),
            mainHandSlot = 4,
            mode = PlayerMode.ADVENTURE,
            item = ItemData(byteArrayOf(1, 2, 3)),
        )

    @Test
    fun encodesTheFixedFormatAndRejectsChangedRecordBytes() {
        val fixedFormat =
            "0000000336a8007918c7439db06f9d79ca220a2f0403010203" +
                "3185493e40dd040258c899e71821674c04ff9f6228914cda307d02753551a207"
        val encoded = BedRefundRecordCodec.encode(refund)
        assertArrayEquals(HexFormat.of().parseHex(fixedFormat), encoded)
        assertEquals(refund, BedRefundRecordCodec.decode(refund.id, encoded))

        for (index in encoded.indices) {
            val corrupt = encoded.copyOf()
            corrupt[index] = (corrupt[index].toInt() xor 1).toByte()
            assertThrows(IllegalArgumentException::class.java) { BedRefundRecordCodec.decode(refund.id, corrupt) }
        }

        assertThrows(IllegalArgumentException::class.java) { BedRefundRecordCodec.decode(refund.playerId, encoded) }
    }

    @Test
    fun keepsAnOccupiedPathAndPublishesItsStagedRefundOnlyOnce(
        @TempDir directory: Path,
    ) {
        val store = storeIn(directory)
        val target = directory.resolve("${refund.id}.bin")
        val staged = directory.resolve("${refund.id}.staged")
        val legacy = byteArrayOf(0, 0, 0, 2, 81)
        Files.write(target, legacy)

        assertFalse(store.write(refund))
        val encoded = BedRefundRecordCodec.encode(refund)
        assertArrayEquals(legacy, Files.readAllBytes(target))
        assertArrayEquals(encoded, Files.readAllBytes(staged))

        val archive = Files.move(target, directory.resolve("legacy.keep"))
        val reopened = storeIn(directory)
        assertTrue(reopened.load().isEmpty())
        assertTrue(reopened.write(refund))
        assertTrue(reopened.write(refund))
        assertArrayEquals(legacy, Files.readAllBytes(archive))
        assertArrayEquals(encoded, Files.readAllBytes(target))
        assertFalse(Files.exists(staged))
    }

    @Test
    fun refusesToReplaceIncompleteStaging(
        @TempDir directory: Path,
    ) {
        val store = storeIn(directory)
        val staged = directory.resolve("${refund.id}.staged")
        val incomplete = byteArrayOf(0, 0, 0, 3)
        Files.write(staged, incomplete)

        assertFalse(store.write(refund))
        assertArrayEquals(incomplete, Files.readAllBytes(staged))
        assertFalse(Files.exists(directory.resolve("${refund.id}.bin")))
    }

    private fun storeIn(directory: Path): BedRefundStore {
        val logger = Logger.getAnonymousLogger().apply { useParentHandlers = false }
        return BedRefundStore(directory, logger)
    }
}

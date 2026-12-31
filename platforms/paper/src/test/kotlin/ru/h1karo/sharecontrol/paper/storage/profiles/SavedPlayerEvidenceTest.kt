// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.storage.profiles

import net.kyori.adventure.nbt.BinaryTagIO
import net.kyori.adventure.nbt.CompoundBinaryTag
import org.bukkit.NamespacedKey
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import ru.h1karo.sharecontrol.paper.storage.profiles.SavedPlayerEvidence.SavedMarker
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID

internal class SavedPlayerEvidenceTest {
    private val player = UUID.fromString("76db3f72-9fb5-47e8-90f7-c92f2370153d")
    private val key = requireNotNull(NamespacedKey.fromString("sharecontrol:bed_refund_receipt_test"))

    @Test
    fun distinguishesAReadableMissingMarkerFromAnUnavailableCheckpoint(
        @TempDir level: Path,
    ) {
        val saved = PlayerFiles { level }
        val primary = Files.createDirectories(level.resolve("players/data")).resolve("$player.dat")
        assertEquals(SavedMarker.Unavailable, saved.readPrimary(player).marker(key))

        writePlayer(primary, CompoundBinaryTag.empty())
        assertEquals(SavedMarker.Missing, saved.readPrimary(player).marker(key))

        val wrongType = CompoundBinaryTag.builder().putString(key.toString(), "manual recovery").build()
        writePlayer(primary, wrongType)
        assertEquals(SavedMarker.Unavailable, saved.readPrimary(player).marker(key))

        Files.writeString(primary, "incomplete write")
        assertEquals(SavedMarker.Unavailable, saved.readPrimary(player).marker(key))
    }

    @Test
    fun confirmsOnlyTheByteArrayInThePrimaryFile(
        @TempDir level: Path,
    ) {
        val saved = PlayerFiles { level }
        val directory = Files.createDirectories(level.resolve("players/data"))
        val expected = byteArrayOf(1, 3, 5)
        val values = CompoundBinaryTag.builder().putByteArray(key.toString(), expected).build()
        writePlayer(directory.resolve("$player.dat_old"), values)
        assertFalse(saved.readPrimary(player).contains(key, expected))

        writePlayer(directory.resolve("$player.dat"), values)
        val marker = assertInstanceOf(SavedMarker.Available::class.java, saved.readPrimary(player).marker(key))
        assertArrayEquals(expected, marker.bytes)
        assertTrue(saved.readPrimary(player).contains(key, expected))
        assertFalse(saved.readPrimary(player).contains(key, byteArrayOf(1, 3, 4)))
    }

    @Test
    fun requiresDebitAndRollbackTogetherInTheSamePrimarySave(
        @TempDir level: Path,
    ) {
        val saved = PlayerFiles { level }
        val directory = Files.createDirectories(level.resolve("players/data"))
        val primary = directory.resolve("$player.dat")
        val debit = requireNotNull(NamespacedKey.fromString("sharecontrol:bed_refund_debit_test"))
        val due = requireNotNull(NamespacedKey.fromString("sharecontrol:bed_refund_due_test"))
        val item = byteArrayOf(1, 2, 3)
        val expected = mapOf(debit to item, due to item)
        val values = CompoundBinaryTag.builder().putByteArray(debit.toString(), item)
        writePlayer(primary, values.build())
        assertFalse(saved.readPrimary(player).containsAll(expected))

        writePlayer(directory.resolve("$player.dat_old"), values.putByteArray(due.toString(), item).build())
        writePlayer(primary, CompoundBinaryTag.builder().putByteArray(due.toString(), item).build())
        assertFalse(saved.readPrimary(player).containsAll(expected))

        writePlayer(primary, values.putByteArray(debit.toString(), byteArrayOf(4)).build())
        assertFalse(saved.readPrimary(player).containsAll(expected))
        writePlayer(primary, values.putByteArray(debit.toString(), item).build())
        assertTrue(saved.readPrimary(player).containsAll(expected))

        Files.writeString(primary, "truncated")
        assertFalse(saved.readPrimary(player).containsAll(expected))
    }

    private fun writePlayer(
        path: Path,
        values: CompoundBinaryTag,
    ) {
        val playerTag = CompoundBinaryTag.builder().put("BukkitValues", values).build()
        BinaryTagIO.writer().write(playerTag, path, BinaryTagIO.Compression.GZIP)
    }
}

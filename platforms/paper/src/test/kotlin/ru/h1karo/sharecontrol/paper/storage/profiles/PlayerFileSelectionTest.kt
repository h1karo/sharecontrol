// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.storage.profiles

import net.kyori.adventure.nbt.BinaryTagIO
import net.kyori.adventure.nbt.CompoundBinaryTag
import org.bukkit.GameMode
import org.bukkit.NamespacedKey
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import ru.h1karo.sharecontrol.paper.bootstrap.SavedPlayerMode
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID

internal class PlayerFileSelectionTest {
    @Test
    fun onlyLoginMayUseBackupAndOnlyWhenPrimaryIsAbsent(
        @TempDir level: Path,
    ) {
        val id = UUID.randomUUID()
        val key = NamespacedKey("sharecontrol", "bed_refund_receipt_test")
        val receipt = byteArrayOf(1, 0, 3)
        val values = CompoundBinaryTag.builder().putByteArray(key.toString(), receipt).build()
        val data =
            CompoundBinaryTag
                .builder()
                .putInt("playerGameType", 0)
                .put("BukkitValues", values)
                .build()
        val directory = Files.createDirectories(level.resolve("players/data"))
        val primary = directory.resolve("$id.dat")
        val backup = directory.resolve("$id.dat_old")
        BinaryTagIO.writer().write(data, backup, BinaryTagIO.Compression.GZIP)
        val original = Files.readAllBytes(backup)
        val login = SavedPlayerMode(level, onlineMode = false)
        val evidence = PlayerFiles { level }

        assertEquals(GameMode.SURVIVAL, login.read(id, "Reader")?.mode)
        assertFalse(evidence.readPrimary(id).contains(key, receipt))
        assertEquals(SavedPlayerEvidence.SavedMarker.Unavailable, evidence.readPrimary(id).marker(key))
        assertFalse(Files.exists(primary))

        Files.writeString(primary, "broken")
        assertThrows(IOException::class.java) { login.read(id, "Reader") }
        assertFalse(evidence.readPrimary(id).contains(key, receipt))
        assertEquals(SavedPlayerEvidence.SavedMarker.Unavailable, evidence.readPrimary(id).marker(key))
        assertEquals("broken", Files.readString(primary))
        assertArrayEquals(original, Files.readAllBytes(backup))

        Files.write(primary, original)
        assertEquals(GameMode.SURVIVAL, login.read(id, "Reader")?.mode)
        assertTrue(evidence.readPrimary(id).contains(key, receipt))
    }
}

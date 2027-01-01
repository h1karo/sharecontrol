// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.worldpolicy.admission

import org.bukkit.GameMode
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import ru.h1karo.sharecontrol.paper.storage.saves.PlayerFiles
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID

internal class SavedPlayerModeTest {
    @Test
    fun readsPrimaryDataBeforeTheBackup(
        @TempDir level: Path,
    ) {
        val id = UUID.randomUUID()
        writePlayerMode(level, id, 0)
        writePlayerMode(level, id, 1, ".dat_old")

        assertEquals(GameMode.SURVIVAL, SavedPlayerMode(PlayerFiles { level }, false).read(id, "Reader")?.mode)
    }

    @Test
    fun usesTheBackupWhenPrimaryDataIsMissing(
        @TempDir level: Path,
    ) {
        val id = UUID.randomUUID()
        writePlayerMode(level, id, 1, ".dat_old")

        assertEquals(GameMode.CREATIVE, SavedPlayerMode(PlayerFiles { level }, false).read(id, "Reader")?.mode)
    }

    @Test
    fun checksTheOfflineUuidBeforePaperMigratesIt(
        @TempDir level: Path,
    ) {
        val id = UUID.randomUUID()
        val offlineId = UUID.nameUUIDFromBytes("OfflinePlayer:Reader".toByteArray())
        val path = writePlayerMode(level, offlineId, 1)
        writePlayerMode(level, id, 0, ".dat_old")

        val saved = SavedPlayerMode(PlayerFiles { level }, true).read(id, "Reader")

        assertEquals(GameMode.CREATIVE, saved?.mode)
        assertTrue(saved?.isOfflineFallback == true)
        assertTrue(Files.exists(path))
    }

    @Test
    fun separatesMissingProfilesFromUnreadableData(
        @TempDir level: Path,
    ) {
        val id = UUID.randomUUID()
        val savedMode = SavedPlayerMode(PlayerFiles { level }, false)

        assertNull(savedMode.read(id, "Reader"))

        val path = writePlayerMode(level, id, 1)
        Files.writeString(path, "unreadable")
        assertThrows(IOException::class.java) { savedMode.read(id, "Reader") }
    }
}

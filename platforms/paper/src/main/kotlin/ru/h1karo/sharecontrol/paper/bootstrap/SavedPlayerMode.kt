// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.bootstrap

import net.kyori.adventure.nbt.BinaryTagIO
import net.kyori.adventure.nbt.IntBinaryTag
import org.bukkit.GameMode
import java.io.IOException
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.util.UUID

/** Reads Paper 26.3's saved mode before the server loads or migrates the player file. */
internal class SavedPlayerMode(
    levelDirectory: Path,
    private val onlineMode: Boolean,
) {
    private val playerDirectory = levelDirectory.resolve("players/data")

    /**
     * A missing file means a new player. An unrecognizable or unreadable save prevents recovery admission.
     * Paper tries the primary data before its backup and checks the offline UUID in online mode.
     */
    fun read(
        id: UUID,
        name: String,
    ): SavedMode? {
        val offlineId = if (onlineMode) UUID.nameUUIDFromBytes("OfflinePlayer:$name".toByteArray()) else null

        return SAVE_SUFFIXES.firstNotNullOfOrNull { suffix ->
            readFile(id, suffix, isOfflineFallback = false)
                ?: offlineId?.let { readFile(it, suffix, isOfflineFallback = true) }
        }
    }

    data class SavedMode(
        val mode: GameMode,
        val isOfflineFallback: Boolean,
    )

    @Suppress("TooGenericExceptionCaught")
    private fun readFile(
        id: UUID,
        suffix: String,
        isOfflineFallback: Boolean,
    ): SavedMode? {
        val input =
            try {
                Files.newInputStream(playerDirectory.resolve("$id$suffix"))
            } catch (_: NoSuchFileException) {
                return null
            }

        val tag =
            try {
                input.use { NBT_READER.read(it, BinaryTagIO.Compression.GZIP) }
            } catch (failure: RuntimeException) {
                // Malformed NBT structures can fail validation with an unchecked exception.
                throw IOException("Cannot read player data in $id$suffix", failure)
            }

        val mode =
            when ((tag.get("playerGameType") as? IntBinaryTag)?.value()) {
                SURVIVAL_ID -> GameMode.SURVIVAL
                CREATIVE_ID -> GameMode.CREATIVE
                ADVENTURE_ID -> GameMode.ADVENTURE
                SPECTATOR_ID -> GameMode.SPECTATOR
                else -> throw IOException("Unrecognized playerGameType in $id$suffix")
            }
        return SavedMode(mode, isOfflineFallback)
    }

    private companion object {
        const val SURVIVAL_ID = 0
        const val CREATIVE_ID = 1
        const val ADVENTURE_ID = 2
        const val SPECTATOR_ID = 3
        val SAVE_SUFFIXES = listOf(".dat", ".dat_old")
        val NBT_READER = BinaryTagIO.reader(16L * 1024 * 1024)
    }
}

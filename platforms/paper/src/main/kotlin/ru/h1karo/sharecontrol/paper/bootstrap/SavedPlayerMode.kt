// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.bootstrap

import net.kyori.adventure.nbt.IntBinaryTag
import org.bukkit.GameMode
import ru.h1karo.sharecontrol.paper.storage.profiles.PlayerFiles
import ru.h1karo.sharecontrol.paper.storage.profiles.PlayerFiles.Save
import java.io.IOException
import java.nio.file.Path
import java.util.UUID

/** Reads Paper 26.3's saved mode before the server loads or migrates the player file. */
internal class SavedPlayerMode(
    levelDirectory: Path,
    private val onlineMode: Boolean,
) {
    private val files = PlayerFiles { levelDirectory }

    /**
     * A missing file means a new player. An unrecognizable or unreadable save prevents recovery admission.
     * Paper tries the primary data before its backup and checks the offline UUID in online mode.
     */
    fun read(
        id: UUID,
        name: String,
    ): SavedMode? {
        val offlineId = if (onlineMode) UUID.nameUUIDFromBytes("OfflinePlayer:$name".toByteArray()) else null

        return listOf(Save.PRIMARY, Save.BACKUP).firstNotNullOfOrNull { save ->
            readFile(id, save, isOfflineFallback = false)
                ?: offlineId?.let { readFile(it, save, isOfflineFallback = true) }
        }
    }

    data class SavedMode(
        val mode: GameMode,
        val isOfflineFallback: Boolean,
    )

    private fun readFile(
        id: UUID,
        save: Save,
        isOfflineFallback: Boolean,
    ): SavedMode? {
        val tag = files.find(id, save) ?: return null
        val mode =
            when ((tag.get("playerGameType") as? IntBinaryTag)?.value()) {
                SURVIVAL_ID -> GameMode.SURVIVAL
                CREATIVE_ID -> GameMode.CREATIVE
                ADVENTURE_ID -> GameMode.ADVENTURE
                SPECTATOR_ID -> GameMode.SPECTATOR
                else -> throw IOException("Unrecognized playerGameType in $id${save.suffix}")
            }
        return SavedMode(mode, isOfflineFallback)
    }

    private companion object {
        const val SURVIVAL_ID = 0
        const val CREATIVE_ID = 1
        const val ADVENTURE_ID = 2
        const val SPECTATOR_ID = 3
    }
}

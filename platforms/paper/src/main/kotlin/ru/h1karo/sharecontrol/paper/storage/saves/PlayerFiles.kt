// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.storage.saves

import net.kyori.adventure.nbt.BinaryTagIO
import net.kyori.adventure.nbt.CompoundBinaryTag
import java.io.IOException
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.util.UUID

/** Reads one Paper 26.3 save. Callers decide whether another identity or save is admissible. */
internal class PlayerFiles(
    private val levelDirectory: () -> Path,
) {
    /** Capture the directory on the server thread before asynchronous login reads. */
    fun forCurrentLevel(): PlayerFiles {
        val directory = levelDirectory()
        return PlayerFiles { directory }
    }

    /** Capture one primary file, retaining any read failure for the caller's recovery boundary. */
    @Suppress("TooGenericExceptionCaught")
    fun readPrimary(id: UUID): SavedPlayerEvidence =
        try {
            SavedPlayerEvidence(find(id, Save.PRIMARY))
        } catch (failure: IOException) {
            SavedPlayerEvidence(null, failure)
        } catch (failure: RuntimeException) {
            SavedPlayerEvidence(null, failure)
        }

    /** Returns null only for an absent file at open. Invalid or unreadable data throws [IOException]. */
    @Suppress("TooGenericExceptionCaught")
    fun find(
        id: UUID,
        save: Save,
    ): CompoundBinaryTag? {
        val file = levelDirectory().resolve("players/data").resolve("$id${save.suffix}")
        val input =
            try {
                Files.newInputStream(file)
            } catch (_: NoSuchFileException) {
                return null
            }

        return try {
            input.use { reader.read(it, BinaryTagIO.Compression.GZIP) }
        } catch (failure: RuntimeException) {
            // Malformed NBT structures can fail validation with an unchecked exception.
            throw IOException("Cannot read player data in ${file.fileName}", failure)
        }
    }

    enum class Save(
        val suffix: String,
    ) {
        PRIMARY(".dat"),
        BACKUP(".dat_old"),
    }

    private companion object {
        val reader: BinaryTagIO.Reader = BinaryTagIO.reader(16L * 1024 * 1024)
    }
}

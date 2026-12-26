// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.storage.profiles

import net.kyori.adventure.nbt.BinaryTagIO
import net.kyori.adventure.nbt.ByteArrayBinaryTag
import net.kyori.adventure.nbt.CompoundBinaryTag
import org.bukkit.NamespacedKey
import java.io.IOException
import java.nio.file.Path
import java.util.UUID

/** Confirms a checkpoint in Paper 26.3's primary player file. */
internal class SavedPlayerProfiles(
    levelDirectory: Path,
) {
    private val playerDirectory = levelDirectory.resolve("players/data")

    fun contains(
        id: UUID,
        key: NamespacedKey,
        expected: ByteArray,
    ): Boolean {
        val actual = readMarker(id, key) as? SavedMarker.Available
        return actual?.bytes?.contentEquals(expected) == true
    }

    fun containsAll(
        id: UUID,
        expected: Map<NamespacedKey, ByteArray>,
    ): Boolean =
        try {
            val values = readPlayer(id).get("BukkitValues") as? CompoundBinaryTag
            values != null &&
                expected.all { (key, bytes) ->
                    val marker = values.get(key.toString()) as? ByteArrayBinaryTag
                    marker != null && marker.value().contentEquals(bytes)
                }
        } catch (_: IOException) {
            false
        } catch (_: RuntimeException) {
            false
        }

    private fun readPlayer(id: UUID): CompoundBinaryTag {
        val file = playerDirectory.resolve("$id.dat")
        return reader.read(file, BinaryTagIO.Compression.GZIP)
    }

    /** A missing marker is authoritative only when the primary player file could be read. */
    fun readMarker(
        id: UUID,
        key: NamespacedKey,
    ): SavedMarker =
        try {
            val player = readPlayer(id)
            when (val values = player.get("BukkitValues")) {
                null -> {
                    SavedMarker.Missing
                }

                is CompoundBinaryTag -> {
                    when (val marker = values.get(key.toString())) {
                        null -> SavedMarker.Missing
                        is ByteArrayBinaryTag -> SavedMarker.Available(marker.value())
                        else -> SavedMarker.Unavailable
                    }
                }

                else -> {
                    SavedMarker.Unavailable
                }
            }
        } catch (_: IOException) {
            SavedMarker.Unavailable
        } catch (_: RuntimeException) {
            SavedMarker.Unavailable
        }

    sealed interface SavedMarker {
        data object Missing : SavedMarker

        class Available(
            val bytes: ByteArray,
        ) : SavedMarker

        data object Unavailable : SavedMarker
    }

    private companion object {
        val reader: BinaryTagIO.Reader = BinaryTagIO.reader(16L * 1024 * 1024)
    }
}

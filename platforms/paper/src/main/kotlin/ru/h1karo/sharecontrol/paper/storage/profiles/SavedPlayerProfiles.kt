// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.storage.profiles

import net.kyori.adventure.nbt.BinaryTagIO
import net.kyori.adventure.nbt.ByteArrayBinaryTag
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
    ): Boolean =
        try {
            val file = playerDirectory.resolve("$id.dat")
            val player = reader.read(file, BinaryTagIO.Compression.GZIP)
            val actual = player.getCompound("BukkitValues").get(key.toString()) as? ByteArrayBinaryTag
            actual?.value()?.contentEquals(expected) == true
        } catch (_: IOException) {
            false
        } catch (_: RuntimeException) {
            false
        }

    private companion object {
        val reader: BinaryTagIO.Reader = BinaryTagIO.reader(16L * 1024 * 1024)
    }
}

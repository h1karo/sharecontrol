// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.worldpolicy.admission

import net.kyori.adventure.nbt.BinaryTagIO
import net.kyori.adventure.nbt.CompoundBinaryTag
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID

internal fun writePlayerMode(
    level: Path,
    id: UUID,
    mode: Int,
    suffix: String = ".dat",
): Path {
    val directory = Files.createDirectories(level.resolve("players/data"))
    val path = directory.resolve("$id$suffix")
    val tag =
        CompoundBinaryTag
            .builder()
            .putInt("playerGameType", mode)
            .putString("fixture", "inventory")
            .build()

    BinaryTagIO.writer().write(tag, path, BinaryTagIO.Compression.GZIP)
    return path
}

// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks.marks.chunk

import org.bukkit.World
import org.bukkit.persistence.PersistentDataContainer
import ru.h1karo.sharecontrol.paper.blocks.position.ChunkPosition
import ru.h1karo.sharecontrol.paper.blocks.position.isLoaded

internal fun markContainer(
    world: World,
    chunk: ChunkPosition,
): PersistentDataContainer? {
    if (!world.isLoaded(chunk)) {
        return null
    }

    return world.getChunkAt(chunk.x, chunk.z).persistentDataContainer
}

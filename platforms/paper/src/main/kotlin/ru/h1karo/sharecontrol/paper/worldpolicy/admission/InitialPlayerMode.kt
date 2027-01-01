// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.worldpolicy.admission

import org.bukkit.GameMode
import org.bukkit.Server
import java.io.IOException

/** Reads the dedicated server default used by the Paper 26.3 player constructor. */
internal fun Server.readInitialPlayerMode(): GameMode {
    val mode =
        try {
            // Bukkit's defaultGameMode reads the overworld mode, which can differ from the login default.
            val minecraftServer = javaClass.getMethod("getServer").invoke(this)
            minecraftServer?.let { dedicatedServer ->
                dedicatedServer.javaClass.getMethod("getDefaultGameType").invoke(dedicatedServer) as? Enum<*>
            }
        } catch (failure: ReflectiveOperationException) {
            throw IOException("Cannot read the Paper initial player mode", failure)
        }

    return GameMode.entries.firstOrNull { it.name == mode?.name }
        ?: throw IOException("Paper reported an unknown initial player mode")
}

package ru.h1karo.sharecontrol.paper.bootstrap

import org.bukkit.GameMode
import org.bukkit.Server
import java.io.IOException

/** Reads the dedicated server default used by the Paper 26.3 player constructor. */
internal fun Server.readInitialPlayerMode(): GameMode {
    val mode =
        try {
            // Bukkit's defaultGameMode reads the overworld mode, which can differ from the login default.
            val minecraftServer = javaClass.getMethod("getServer").invoke(this)
            minecraftServer?.let { it.javaClass.getMethod("getDefaultGameType").invoke(it) as? Enum<*> }
        } catch (failure: ReflectiveOperationException) {
            throw IOException("Cannot read the Paper initial player mode", failure)
        }
    return GameMode.entries.firstOrNull { it.name == mode?.name }
        ?: throw IOException("Paper reported an unknown initial player mode")
}

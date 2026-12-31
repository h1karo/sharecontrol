// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.restrictions.production

import org.bukkit.Material
import org.bukkit.World
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.block.data.type.Chest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarkReadResult
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarks
import ru.h1karo.sharecontrol.core.restrictions.interaction.MachineProduction.UNAVAILABLE
import ru.h1karo.sharecontrol.paper.blocks.testing.blockProxy
import ru.h1karo.sharecontrol.paper.config.PluginSettings
import ru.h1karo.sharecontrol.paper.config.PluginSettingsSnapshot
import java.lang.reflect.Proxy
import java.util.UUID

internal class ProductionOriginsTest {
    private val checked = mutableListOf<Int>()
    private val id = UUID.randomUUID()
    private val world =
        World::class.java.cast(
            Proxy.newProxyInstance(World::class.java.classLoader, arrayOf(World::class.java)) { _, method, args ->
                when (method.name) {
                    "getUID" -> id
                    "getName" -> "origin"
                    "isChunkLoaded" -> loaded(args[0] as Int)
                    else -> error(method.name)
                }
            },
        )
    private val settings =
        object : PluginSettings {
            override val current = PluginSettingsSnapshot.recovery()
        }
    private val data =
        blockProxy(Chest::class.java) {
            when (it) {
                "getType" -> Chest.Type.LEFT
                "getFacing" -> BlockFace.NORTH
                else -> error(it)
            }
        }
    private val target =
        blockProxy(Block::class.java) {
            when (it) {
                "getWorld" -> world
                "getX" -> 15
                "getY", "getZ" -> 0
                "getType" -> Material.CHEST
                "getBlockData" -> data
                else -> error(it)
            }
        }

    private fun loaded(x: Int): Boolean {
        checked += x
        return x == 0
    }

    @Test
    fun unavailableOriginStopsBeforeLookingForTheOtherHalf() {
        val origins = origins(BlockMarkReadResult.Unavailable)
        assertEquals(UNAVAILABLE, origins.readTargetAndReportFailure(target))
        assertEquals(listOf(0), checked)
    }

    @Test
    fun unloadedPartnerPreventsInventoryLookupAcrossTheBoundary() {
        val origins = origins(BlockMarkReadResult.Unmarked)
        assertEquals(UNAVAILABLE, origins.readTargetAndReportFailure(target))
        assertEquals(listOf(0, 1), checked)
    }

    private fun origins(result: BlockMarkReadResult): ProductionOrigins {
        val marks =
            blockProxy(BlockMarks::class.java) {
                check(it == "read")
                result
            }
        return ProductionOrigins(settings, marks) { false }
    }
}

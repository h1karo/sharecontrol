// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks.changes.reservations

import org.bukkit.World
import org.bukkit.block.Block
import org.bukkit.plugin.Plugin
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import ru.h1karo.sharecontrol.core.blocks.marks.BlockPosition
import ru.h1karo.sharecontrol.core.context.WorldId
import java.lang.reflect.Proxy
import java.util.UUID

internal class PendingBlockChangesTest {
    @Test
    fun recoveredReservationGuardsOneWorldButStillAllowsDeferredActuatorRestoration() {
        val guarded = BlockPosition(WorldId(UUID(0, 1)), x = -17, y = 0, z = 16)
        val journal = PendingBlockLookup { it == guarded }
        val plugin = proxy(Plugin::class.java) { error("Unexpected plugin call: $it") }
        val pending = PendingBlockChanges(plugin, journal)
        val block = block(guarded)
        assertTrue(pending.contains(block))
        assertFalse(pending.contains(guarded.copy(world = WorldId(UUID(0, 2)))))
        assertThrows<ReservationException.Conflict> {
            pending.reserve(listOf(block)) { error("Rejected work cannot settle") }
        }

        var restores = 0
        pending.restoreAfterDispatch(listOf(block)) { restores++ }
        assertEquals(0, restores)
        pending.settle()
        pending.close()
        assertEquals(1, restores)
        assertTrue(journal.contains(guarded))
    }

    private fun block(position: BlockPosition): Block {
        val world =
            proxy(World::class.java) { method ->
                when (method) {
                    "getUID" -> position.world.value
                    "hashCode" -> position.world.hashCode()
                    else -> error(method)
                }
            }
        return proxy(Block::class.java) { method ->
            when (method) {
                "getWorld" -> world
                "getX" -> position.x
                "getY" -> position.y
                "getZ" -> position.z
                else -> error(method)
            }
        }
    }

    private fun <T> proxy(
        type: Class<T>,
        read: (String) -> Any,
    ): T = type.cast(Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { _, method, _ -> read(method.name) })
}

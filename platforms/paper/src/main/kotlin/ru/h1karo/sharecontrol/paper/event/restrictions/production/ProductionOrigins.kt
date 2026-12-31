// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.restrictions.production

import com.google.inject.Inject
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.block.Chest
import org.bukkit.block.data.Directional
import org.bukkit.block.data.type.Crafter
import org.bukkit.entity.Vehicle
import org.bukkit.inventory.BlockInventoryHolder
import org.bukkit.inventory.DoubleChestInventory
import org.bukkit.inventory.Inventory
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarks
import ru.h1karo.sharecontrol.core.restrictions.interaction.MachineProduction
import ru.h1karo.sharecontrol.core.restrictions.interaction.MachineProduction.ALLOW
import ru.h1karo.sharecontrol.core.restrictions.interaction.MachineProduction.UNAVAILABLE
import ru.h1karo.sharecontrol.core.restrictions.interaction.machineProduction
import ru.h1karo.sharecontrol.paper.blocks.changes.reservations.PendingBlockLookup
import ru.h1karo.sharecontrol.paper.blocks.position.isBlockChunkLoaded
import ru.h1karo.sharecontrol.paper.blocks.position.position
import ru.h1karo.sharecontrol.paper.config.PluginSettings
import org.bukkit.block.data.type.Chest as ChestData

/** Reads live origins in order. The mark store reports read failures before returning an unavailable origin. */
internal class ProductionOrigins
    @Inject
    constructor(
        private val settings: PluginSettings,
        private val marks: BlockMarks,
        private val pending: PendingBlockLookup,
    ) {
        fun readOutputAndReportFailure(source: Block): MachineProduction {
            val target = findOutput(source) ?: return UNAVAILABLE
            val result = readAndReportFailure(source)
            return if (result == ALLOW) readTargetAndReportFailure(target) else result
        }

        private fun findOutput(source: Block): Block? {
            val facing =
                when (val data = source.blockData) {
                    is Directional -> data.facing
                    is Crafter -> BlockFace.valueOf(data.orientation.name.substringBefore('_'))
                    else -> return null
                }
            return source.getRelative(facing)
        }

        // Paper can wrap a compound container in a plain inventory with no holder.
        // Its location identifies the first half. Require a live pair before trusting it.
        fun readContainerAndReportFailure(inventory: Inventory): MachineProduction {
            if (inventory is DoubleChestInventory || inventory.getHolder(false) != null) {
                return readAndReportFailure(inventory)
            }

            val location = inventory.location?.takeIf { it.isWorldLoaded && it.isChunkLoaded }
            val pair = location?.block?.findLoadedPair()
            return if (pair != null && inventory.size == pair.size) readAndReportFailure(pair) else UNAVAILABLE
        }

        fun readTargetAndReportFailure(target: Block): MachineProduction {
            val result = if (target.isBlockChunkLoaded()) readAndReportFailure(target) else UNAVAILABLE
            if (result != ALLOW) {
                return result
            }

            val data = target.blockData
            val paired = data is ChestData && data.type != ChestData.Type.SINGLE
            return if (paired) target.findLoadedPair()?.let(::readAndReportFailure) ?: UNAVAILABLE else ALLOW
        }

        fun readAndReportFailure(inventory: Inventory): MachineProduction {
            if (inventory is DoubleChestInventory) {
                val left = readAndReportFailure(inventory.leftSide)
                return if (left == ALLOW) readAndReportFailure(inventory.rightSide) else left
            }

            return when (val holder = inventory.getHolder(false)) {
                is BlockInventoryHolder -> readAndReportFailure(holder.block)
                is Vehicle -> ALLOW
                else -> UNAVAILABLE
            }
        }

        fun readAndReportFailure(block: Block): MachineProduction {
            val position = block.position()
            if (pending.contains(position)) {
                return UNAVAILABLE
            }

            val rules = settings.current.worlds.resolve(block.world.name)
            val origin = marks.read(position, block.type.key.key)
            return rules.machineProduction(origin)
        }
    }

// Requesting Chest.inventory can load a neighboring chunk. Resolve the partner first.
private fun Block.findLoadedPair(): DoubleChestInventory? {
    val data = blockData as? ChestData ?: return null
    val direction =
        when (data.type) {
            ChestData.Type.LEFT -> 1
            ChestData.Type.RIGHT -> -1
            ChestData.Type.SINGLE -> 0
        }
    val otherX = x - direction * data.facing.modZ
    val otherZ = z + direction * data.facing.modX
    val available = direction != 0 && world.isBlockChunkLoaded(otherX, otherZ)
    val chest = if (available) getState(false) as? Chest else null
    return chest?.inventory as? DoubleChestInventory
}

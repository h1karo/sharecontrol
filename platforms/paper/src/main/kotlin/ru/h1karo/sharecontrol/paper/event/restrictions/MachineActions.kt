// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.restrictions

import com.google.inject.Inject
import io.papermc.paper.event.block.BlockPreDispenseEvent
import io.papermc.paper.event.entity.ItemTransportingEntitySortEvent
import io.papermc.paper.event.entity.ItemTransportingEntityValidateTargetEvent
import io.papermc.paper.event.inventory.PrepareHopperTransferEvent
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.block.Chest
import org.bukkit.block.data.Directional
import org.bukkit.block.data.type.Crafter
import org.bukkit.entity.Vehicle
import org.bukkit.event.Event
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.block.CrafterCraftEvent
import org.bukkit.event.inventory.InventoryMoveItemEvent
import org.bukkit.event.inventory.InventoryPickupItemEvent
import org.bukkit.inventory.BlockInventoryHolder
import org.bukkit.inventory.DoubleChestInventory
import org.bukkit.inventory.Inventory
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarks
import ru.h1karo.sharecontrol.core.restrictions.interaction.ProductionDecision
import ru.h1karo.sharecontrol.core.restrictions.interaction.machineProduction
import ru.h1karo.sharecontrol.paper.blocks.PendingBlockLookup
import ru.h1karo.sharecontrol.paper.blocks.position
import ru.h1karo.sharecontrol.paper.config.PluginSettings
import org.bukkit.block.data.type.Chest as ChestData

private const val CHUNK_SHIFT = 4

internal class MachineActions
    @Inject
    constructor(
        private val origins: ProductionOrigins,
    ) : Listener {
        @EventHandler(priority = EventPriority.MONITOR)
        fun validate(event: ItemTransportingEntityValidateTargetEvent) {
            if (event.isAllowed && !origins.ordinaryTarget(event.block)) {
                event.isAllowed = false
            }
        }

        @EventHandler(priority = EventPriority.MONITOR)
        fun sort(event: ItemTransportingEntitySortEvent) {
            if (event.result != Event.Result.DENY && !origins.canSort(event.containerInventory)) {
                event.result = Event.Result.DENY
            }
        }

        @EventHandler(priority = EventPriority.MONITOR)
        fun prepare(event: PrepareHopperTransferEvent) {
            if (!origins.ordinary(event.source) || !origins.ordinary(event.destination)) {
                for (slot in 0 until event.source.size) {
                    event.setSlotAllowed(slot, false)
                }
            }
        }

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        fun move(event: InventoryMoveItemEvent) {
            if (!origins.ordinary(event.source) || !origins.ordinary(event.destination)) {
                event.isCancelled = true
            }
        }

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        fun pickup(event: InventoryPickupItemEvent) {
            if (!origins.ordinary(event.inventory)) {
                event.isCancelled = true
            }
        }

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        fun dispense(event: BlockPreDispenseEvent) {
            if (!origins.canOutput(event.block)) {
                event.isCancelled = true
            }
        }

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        fun craft(event: CrafterCraftEvent) {
            // Cancelling the later move alone can lose the recipe inputs.
            if (!origins.canOutput(event.block)) {
                event.isCancelled = true
            }
        }
    }

internal class ProductionOrigins
    @Inject
    constructor(
        private val settings: PluginSettings,
        private val marks: BlockMarks,
        private val pending: PendingBlockLookup,
    ) {
        fun canOutput(source: Block): Boolean {
            val target = output(source)
            return target != null && ordinary(source) && ordinaryTarget(target)
        }

        private fun output(source: Block): Block? {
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
        fun canSort(inventory: Inventory): Boolean {
            if (inventory is DoubleChestInventory || inventory.getHolder(false) != null) {
                return ordinary(inventory)
            }

            val location = inventory.location?.takeIf { it.isWorldLoaded && it.isChunkLoaded }
            val pair = location?.block?.loadedPair()
            return pair != null && inventory.size == pair.size && ordinary(pair)
        }

        fun ordinaryTarget(target: Block): Boolean {
            val loaded = target.world.isChunkLoaded(target.x shr CHUNK_SHIFT, target.z shr CHUNK_SHIFT)
            if (!loaded || !ordinary(target)) {
                return false
            }

            val data = target.blockData
            val paired = data is ChestData && data.type != ChestData.Type.SINGLE
            return !paired || target.loadedPair()?.let(::ordinary) == true
        }

        fun ordinary(inventory: Inventory): Boolean {
            if (inventory is DoubleChestInventory) {
                return ordinary(inventory.leftSide) && ordinary(inventory.rightSide)
            }

            return when (val holder = inventory.getHolder(false)) {
                is BlockInventoryHolder -> ordinary(holder.block)
                is Vehicle -> true
                else -> false
            }
        }

        fun ordinary(block: Block): Boolean {
            val position = block.position()
            if (pending.contains(position)) {
                return false
            }

            val rules = settings.current.worlds.resolve(block.world.name)
            val origin = marks.read(position, block.type.key.key)
            return rules.machineProduction(origin) == ProductionDecision.ALLOW
        }
    }

// Requesting Chest.inventory can load a neighboring chunk. Resolve the partner first.
private fun Block.loadedPair(): DoubleChestInventory? {
    val data = blockData as? ChestData ?: return null
    val direction =
        when (data.type) {
            ChestData.Type.LEFT -> 1
            ChestData.Type.RIGHT -> -1
            ChestData.Type.SINGLE -> 0
        }
    val otherX = x - direction * data.facing.modZ
    val otherZ = z + direction * data.facing.modX
    val available = direction != 0 && world.isChunkLoaded(otherX shr CHUNK_SHIFT, otherZ shr CHUNK_SHIFT)
    val chest = if (available) getState(false) as? Chest else null
    return chest?.inventory as? DoubleChestInventory
}

// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks.effects

import org.bukkit.block.Block
import org.bukkit.block.BlockState
import org.bukkit.event.Cancellable
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.block.BlockBurnEvent
import org.bukkit.event.block.BlockFertilizeEvent
import org.bukkit.event.block.BlockFormEvent
import org.bukkit.event.block.BlockFromToEvent
import org.bukkit.event.block.BlockGrowEvent
import org.bukkit.event.block.BlockSpreadEvent
import org.bukkit.event.entity.EntityChangeBlockEvent
import org.bukkit.event.world.StructureGrowEvent
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarkReadResult
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarks
import ru.h1karo.sharecontrol.core.blocks.marks.edit.InspectBlockMark
import ru.h1karo.sharecontrol.paper.blocks.changes.reservations.PendingBlockLookup
import ru.h1karo.sharecontrol.paper.blocks.position.isBlockChunkLoaded
import ru.h1karo.sharecontrol.paper.blocks.position.position

/** Paper consumes mutable growth lists after dispatch. Check the final list before any update. */
internal class BlockTransformationGuard(
    marks: BlockMarks,
    private val pending: PendingBlockLookup,
) : Listener {
    private val inspect = InspectBlockMark(marks)

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onFlow(event: BlockFromToEvent) = guard(event, sequenceOf(event.block, event.toBlock))

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onBurn(event: BlockBurnEvent) = guard(event, sequenceOf(event.block))

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onGrow(event: BlockGrowEvent) = guard(event, sequenceOf(event.block))

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onForm(event: BlockFormEvent) = guard(event, sequenceOf(event.block))

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onSpread(event: BlockSpreadEvent) = guard(event, sequenceOf(event.source, event.block))

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onStructureGrow(event: StructureGrowEvent) =
        guard(event, sequenceOf(event.location.block) + event.blocks.asSequence().map(BlockState::getBlock))

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onFertilize(event: BlockFertilizeEvent) =
        guard(event, sequenceOf(event.block) + event.blocks.asSequence().map(BlockState::getBlock))

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onEntityChange(event: EntityChangeBlockEvent) = guard(event, sequenceOf(event.block))

    private fun guard(
        event: Cancellable,
        blocks: Sequence<Block>,
    ) {
        for (block in blocks) {
            val origin = readOrigin(block)
            if (origin != BlockMarkReadResult.Unmarked) {
                event.isCancelled = true
                return
            }
        }
    }

    private fun readOrigin(block: Block): BlockMarkReadResult {
        val world = block.world
        val loaded = world.isBlockChunkLoaded(block.x, block.z)
        return when {
            !loaded || block.y !in world.minHeight until world.maxHeight -> BlockMarkReadResult.Unavailable
            pending.contains(block.position()) -> BlockMarkReadResult.Unavailable
            else -> inspect(block.position(), block.type.key.key)
        }
    }
}

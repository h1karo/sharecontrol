// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks

import io.papermc.paper.block.MovingPiston
import org.bukkit.Material
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.block.PistonMoveReaction
import org.bukkit.block.data.type.Piston
import org.bukkit.block.data.type.PistonHead
import org.bukkit.block.data.type.TechnicalPiston
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.block.BlockExplodeEvent
import org.bukkit.event.block.BlockPhysicsEvent
import org.bukkit.event.block.BlockPistonExtendEvent
import org.bukkit.event.block.BlockPistonRetractEvent
import org.bukkit.event.entity.EntityExplodeEvent
import ru.h1karo.sharecontrol.core.blocks.BlockEffectGuard
import ru.h1karo.sharecontrol.core.blocks.BlockMarkReadResult
import ru.h1karo.sharecontrol.core.blocks.BlockMarks
import ru.h1karo.sharecontrol.core.blocks.InspectBlockMark

// Paper registers a separate handler for each event type and dispatch priority.

@Suppress("TooManyFunctions")
internal class BlockMovementGuard(
    marks: BlockMarks,
    private val pending: PendingBlockChanges,
) : Listener {
    private val inspectBlockMark = InspectBlockMark(marks)
    private val veto = BlockEventVeto()

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onPistonPhysics(event: BlockPhysicsEvent) {
        val piston = extendedStickyPiston(event) ?: return
        veto.apply(event) { permitsPistonPhysics(event.block, piston) }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun finishPistonPhysicsDispatch(event: BlockPhysicsEvent) {
        val piston = extendedStickyPiston(event) ?: return
        veto.finish(event) { permitsPistonPhysics(event.block, piston) }
    }

    private fun extendedStickyPiston(event: BlockPhysicsEvent): Piston? {
        if (event.changedType != Material.STICKY_PISTON) {
            return null
        }

        return (event.changedBlockData as? Piston)?.takeIf { piston -> piston.isExtended }
    }

    private fun permitsPistonPhysics(
        block: Block,
        piston: Piston,
    ): Boolean {
        // Paper can retract a sticky base and head without a retract event if it cannot pull.
        // The neighbor update runs before that choice and can guard both of those positions.
        return !shouldCancel(listOf(block, block.getRelative(piston.facing)))
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onPistonExtend(event: BlockPistonExtendEvent) {
        veto.apply(event) { permitsPistonExtend(event) }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun finishPistonExtendDispatch(event: BlockPistonExtendEvent) {
        veto.finish(event) { permitsPistonExtend(event) }
    }

    private fun permitsPistonExtend(event: BlockPistonExtendEvent): Boolean {
        val candidates = pistonCandidates(event.block, event.blocks, event.direction, event.direction)
        return !shouldCancel(candidates)
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    fun onPistonRetract(event: BlockPistonRetractEvent) {
        veto.apply(event) { permitsPistonRetract(event) }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun finishPistonRetractDispatch(event: BlockPistonRetractEvent) {
        veto.finish(event) { permitsPistonRetract(event) }
    }

    private fun permitsPistonRetract(event: BlockPistonRetractEvent): Boolean {
        val moved = event.blocks.toList()
        // Paper supplies movement direction for a pull and facing direction for an empty retract.
        val headDirection = if (moved.isEmpty()) event.direction else event.direction.oppositeFace
        val candidates = pistonCandidates(event.block, moved, event.direction, headDirection)
        val allowed = !shouldCancel(candidates)
        if (!allowed) {
            restoreCancelledStickyRetraction(event)
        }

        return allowed
    }

    private fun restoreCancelledStickyRetraction(event: BlockPistonRetractEvent) {
        // Paper's sticky retract installs a moving base and may remove the head before its veto event.
        // The veto still prevents moving or destroying any of the blocks in the event.
        val piston = event.block
        val moving = piston.state as? MovingPiston ?: return
        val base = moving.movingBlock as? Piston ?: return
        val isStickyBase = moving.isPistonHead && !moving.isExtending && base.material == Material.STICKY_PISTON
        if (isStickyBase) {
            queueStickyRestoration(event, moving, base)
        }
    }

    private fun queueStickyRestoration(
        event: BlockPistonRetractEvent,
        moving: MovingPiston,
        base: Piston,
    ) {
        val piston = event.block
        val head = piston.getRelative(base.facing)
        val capturedBase = moving.blockData
        val capturedHead = head.blockData
        val restoredHead = Material.PISTON_HEAD.createBlockData() as PistonHead
        restoredHead.facing = base.facing
        restoredHead.type = TechnicalPiston.Type.STICKY
        if (!capturedHead.material.isAir && capturedHead != restoredHead) {
            return
        }

        base.isExtended = true

        pending.add(piston) {
            if (event.isCancelled && piston.blockData == capturedBase && head.blockData == capturedHead) {
                piston.setBlockData(base, false)
                if (capturedHead.material.isAir) {
                    head.setBlockData(restoredHead, false)
                }
            }

            true
        }
    }

    // Paper consumes the mutable block list after dispatch. A HIGHEST listener may still expand it.
    // Use this final veto only for an otherwise accepted blast that would destroy a protected position.
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onBlockExplode(event: BlockExplodeEvent) {
        if (shouldCancel(event.blockList().toList())) {
            event.isCancelled = true
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onEntityExplode(event: EntityExplodeEvent) {
        if (shouldCancel(event.blockList().toList())) {
            event.isCancelled = true
        }
    }

    private fun pistonCandidates(
        piston: Block,
        moved: List<Block>,
        movement: BlockFace,
        head: BlockFace,
    ): Set<Block> =
        buildSet {
            add(piston)
            add(piston.getRelative(head))

            // Paper also lists the blocks the piston breaks. They have no movement destination.
            for (block in moved) {
                add(block)
                if (block.isChunkLoaded() && block.pistonMoveReaction != PistonMoveReaction.BREAK) {
                    add(block.getRelative(movement))
                }
            }
        }

    private fun shouldCancel(candidates: Iterable<Block>): Boolean =
        BlockEffectGuard.shouldCancel(
            candidates
                .filter { block -> block.y in block.world.minHeight until block.world.maxHeight }
                .map(::readCandidate),
        )

    private fun readCandidate(block: Block): BlockMarkReadResult {
        if (pending.contains(block) || !block.isChunkLoaded()) {
            return BlockMarkReadResult.Unavailable
        }

        return inspectBlockMark(block.position(), block.type.key.key)
    }

    private fun Block.isChunkLoaded(): Boolean = world.isChunkLoaded(x shr CHUNK_SHIFT, z shr CHUNK_SHIFT)

    private companion object {
        const val CHUNK_SHIFT = 4
    }
}

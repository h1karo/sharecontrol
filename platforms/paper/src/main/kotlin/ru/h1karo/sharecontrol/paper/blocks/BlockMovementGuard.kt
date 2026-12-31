// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks

import io.papermc.paper.block.MovingPiston
import org.bukkit.Material
import org.bukkit.World
import org.bukkit.block.Block
import org.bukkit.block.data.type.Piston
import org.bukkit.block.data.type.PistonHead
import org.bukkit.block.data.type.TechnicalPiston
import org.bukkit.entity.Creeper
import org.bukkit.entity.TNTPrimed
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.block.BlockExplodeEvent
import org.bukkit.event.block.BlockPhysicsEvent
import org.bukkit.event.block.BlockPistonExtendEvent
import org.bukkit.event.block.BlockPistonRetractEvent
import org.bukkit.event.entity.EntityExplodeEvent
import ru.h1karo.sharecontrol.core.blocks.actions.BlockEffectGuard
import ru.h1karo.sharecontrol.core.blocks.actions.DestructionPlan
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarkReadResult
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarks
import ru.h1karo.sharecontrol.core.blocks.marks.edit.InspectBlockMark
import ru.h1karo.sharecontrol.paper.blocks.beds.BedOriginReader
import ru.h1karo.sharecontrol.paper.blocks.changes.BlockActionDeniedException
import ru.h1karo.sharecontrol.paper.blocks.changes.BlockEventVeto
import ru.h1karo.sharecontrol.paper.blocks.changes.PendingBlockChanges
import ru.h1karo.sharecontrol.paper.blocks.position.chunkPosition
import ru.h1karo.sharecontrol.paper.blocks.position.isBlockChunkLoaded
import ru.h1karo.sharecontrol.paper.blocks.position.position
import java.util.IdentityHashMap

// Paper registers a separate handler for each event type and dispatch priority.

@Suppress("TooManyFunctions")
internal class BlockMovementGuard(
    marks: BlockMarks,
    private val pending: PendingBlockChanges,
    private val movement: PistonMovement,
    private val beds: BedOriginReader,
) : Listener {
    private val inspectBlockMark = InspectBlockMark(marks)
    private val veto = BlockEventVeto()
    private val restorations = IdentityHashMap<BlockPistonRetractEvent, () -> Unit>()

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onPistonPhysics(event: BlockPhysicsEvent) {
        val piston = extendedStickyPiston(event) ?: return
        veto.apply(event) {
            if (!permitsPistonPhysics(event.block, piston)) {
                throw BlockActionDeniedException()
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun finishPistonPhysicsDispatch(event: BlockPhysicsEvent) {
        val piston = extendedStickyPiston(event) ?: return
        // A later listener can attach a protected block after the initial physics decision.
        val allowed = !event.isCancelled && permitsPistonPhysics(event.block, piston)
        val accepted =
            veto.finish(event) {
                if (!allowed) {
                    throw BlockActionDeniedException()
                }
            }
        if (accepted && !allowed) {
            event.isCancelled = true
        }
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
        val head = block.getRelative(piston.facing)
        if (movement.extending(block, head) && head.type == Material.MOVING_PISTON) {
            return true
        }

        val sameChunk = chunkPosition(block.position()) == chunkPosition(head.position())
        return sameChunk && !shouldCancel(listOf(block, head)) && movement.safeHead(block, head)
    }

    @EventHandler(priority = EventPriority.LOWEST)
    fun onPistonExtend(event: BlockPistonExtendEvent) = movement.capture(event, event.blocks)

    @EventHandler(priority = EventPriority.MONITOR)
    fun finishPistonExtendDispatch(event: BlockPistonExtendEvent) = movement.finish(event, event.blocks)

    @EventHandler(priority = EventPriority.LOWEST)
    fun onPistonRetract(event: BlockPistonRetractEvent) {
        captureRetraction(event)
        if (!emptyReturn(event)) {
            movement.capture(event, event.blocks)
        }
    }

    private fun emptyReturn(event: BlockPistonRetractEvent): Boolean =
        event.blocks.isEmpty() && movement.extending(event.block, event.block.getRelative(event.direction))

    @EventHandler(priority = EventPriority.MONITOR)
    fun finishPistonRetractDispatch(event: BlockPistonRetractEvent) {
        if (!emptyReturn(event)) {
            movement.finish(event, event.blocks)
        }

        restorations.remove(event)?.invoke()
    }

    private fun captureRetraction(event: BlockPistonRetractEvent) {
        // Paper can finish a moving head before the veto, and replaces a sticky base as well.
        val piston = event.block
        val moving = piston.state as? MovingPiston
        val base = if (moving != null) moving.movingBlock as? Piston else piston.blockData as? Piston
        val retracting = moving != null && moving.isPistonHead && !moving.isExtending
        val ordinary = base?.material == Material.PISTON && base.isExtended
        if (base != null && (retracting || ordinary)) {
            captureRestoration(event, base)
        }
    }

    private fun captureRestoration(
        event: BlockPistonRetractEvent,
        base: Piston,
    ) {
        val piston = event.block
        val head = piston.getRelative(base.facing)
        val capturedBase = piston.blockData
        val capturedHead = head.blockData
        val restoredHead = Material.PISTON_HEAD.createBlockData() as PistonHead
        restoredHead.facing = base.facing
        if (base.material == Material.STICKY_PISTON) {
            restoredHead.type = TechnicalPiston.Type.STICKY
        }

        if (!capturedHead.material.isAir && capturedHead != restoredHead) {
            return
        }

        base.isExtended = true

        // Reserve only after the final movement check. Retain the actuator observed at LOWEST.
        restorations[event] = {
            pending.restoreAfterDispatch(listOf(piston, head)) {
                val cancelled = event.isCancelled && piston.isBlockChunkLoaded() && head.isBlockChunkLoaded()
                if (cancelled && piston.blockData == capturedBase && head.blockData == capturedHead) {
                    piston.setBlockData(base, false)
                    if (capturedHead.material.isAir) {
                        head.setBlockData(restoredHead, false)
                    }
                }
            }
        }
    }

    // Paper consumes the mutable list after dispatch, including additions from HIGHEST.
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onBlockExplode(event: BlockExplodeEvent) {
        // A bed or anchor may already have consumed the source before dispatch.
        val source = event.explodedBlockState
        event.isCancelled =
            if (source.type.isAir) {
                !filterBlast(event.block.world, event.blockList())
            } else {
                shouldCancel(event.blockList())
            }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onEntityExplode(event: EntityExplodeEvent) {
        val source = event.entity
        event.isCancelled =
            if (source is TNTPrimed || source is Creeper) {
                !filterBlast(event.location.world, event.blockList())
            } else {
                shouldCancel(event.blockList())
            }
    }

    private fun filterBlast(
        world: World,
        blocks: MutableList<Block>,
    ): Boolean {
        if (blocks.any { it.world != world }) {
            return false
        }

        val candidates = blocks.associate { it.position() to readCandidate(it) }
        val plan = DestructionPlan.decide(candidates)
        return try {
            if (plan != null && plan.preserved.isNotEmpty()) {
                blocks.removeIf { it.position() in plan.preserved }
            }

            plan != null
        } catch (_: UnsupportedOperationException) {
            false
        }
    }

    private fun shouldCancel(candidates: Iterable<Block>): Boolean =
        BlockEffectGuard.shouldCancel(
            candidates
                .filter { block -> block.y in block.world.minHeight until block.world.maxHeight }
                .map(::readCandidate),
        )

    private fun readCandidate(block: Block): BlockMarkReadResult {
        val outside = block.y !in block.world.minHeight until block.world.maxHeight
        if (outside || pending.contains(block) || !block.isBlockChunkLoaded()) {
            return BlockMarkReadResult.Unavailable
        }

        // Destroying one unmarked half also destroys its counterpart outside the blast list.
        return if (block.type == Material.WHITE_BED) {
            when (val bed = beds.inspect(block)) {
                BedOriginReader.Result.Unavailable -> BlockMarkReadResult.Unavailable
                BedOriginReader.Result.Unmarked -> BlockMarkReadResult.Unmarked
                is BedOriginReader.Result.Marked -> BlockMarkReadResult.Marked(bed.mark)
            }
        } else {
            inspectBlockMark(block.position(), block.type.key.key)
        }
    }
}

// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks.movement

import io.papermc.paper.block.MovingPiston
import org.bukkit.Material
import org.bukkit.block.Block
import org.bukkit.block.data.BlockData
import org.bukkit.block.data.type.Piston
import org.bukkit.block.data.type.PistonHead
import org.bukkit.block.data.type.TechnicalPiston
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.block.BlockPhysicsEvent
import org.bukkit.event.block.BlockPistonExtendEvent
import org.bukkit.event.block.BlockPistonRetractEvent
import ru.h1karo.sharecontrol.core.blocks.actions.BlockEffectGuard
import ru.h1karo.sharecontrol.paper.blocks.changes.events.BlockActionDeniedException
import ru.h1karo.sharecontrol.paper.blocks.changes.events.BlockEventVeto
import ru.h1karo.sharecontrol.paper.blocks.changes.reservations.PendingBlockChanges
import ru.h1karo.sharecontrol.paper.blocks.effects.BlockEffectOriginReader
import ru.h1karo.sharecontrol.paper.blocks.movement.PistonMovementSafety.Decision
import ru.h1karo.sharecontrol.paper.blocks.position.chunkPosition
import ru.h1karo.sharecontrol.paper.blocks.position.isBlockChunkLoaded
import ru.h1karo.sharecontrol.paper.blocks.position.position
import java.util.IdentityHashMap

internal class PistonListener(
    private val pending: PendingBlockChanges,
    private val movement: PistonMovement,
    private val origins: BlockEffectOriginReader,
) : Listener {
    private val veto = BlockEventVeto()
    private val restorations = IdentityHashMap<BlockPistonRetractEvent, Restoration>()

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onPistonPhysics(event: BlockPhysicsEvent) {
        val piston = extendedStickyPiston(event) ?: return
        veto.apply(event) {
            val decision = evaluatePistonPhysics(event.block, piston)
            if (decision == Decision.DENY) {
                throw BlockActionDeniedException()
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun finishPistonPhysicsDispatch(event: BlockPhysicsEvent) {
        val piston = extendedStickyPiston(event) ?: return
        // A later listener can attach a protected block after the initial physics decision.
        val decision = if (event.isCancelled) Decision.DENY else evaluatePistonPhysics(event.block, piston)
        val accepted =
            veto.finish(event) {
                if (decision == Decision.DENY) {
                    throw BlockActionDeniedException()
                }
            }
        if (accepted && decision == Decision.DENY) {
            event.isCancelled = true
        }
    }

    private fun extendedStickyPiston(event: BlockPhysicsEvent): Piston? {
        if (event.changedType != Material.STICKY_PISTON) {
            return null
        }

        return (event.changedBlockData as? Piston)?.takeIf { piston -> piston.isExtended }
    }

    private fun evaluatePistonPhysics(
        block: Block,
        piston: Piston,
    ): Decision {
        // Paper can retract a sticky base and head without a retract event if it cannot pull.
        // The neighbor update runs before that choice and can guard both of those positions.
        val head = block.getRelative(piston.facing)
        return when {
            movement.extending(base = block, head = head) && head.type == Material.MOVING_PISTON -> {
                Decision.ALLOW
            }

            chunkPosition(block.position()) != chunkPosition(head.position()) -> {
                Decision.DENY
            }

            else -> {
                val marks = origins.readWithinHeight(listOf(block, head))
                if (BlockEffectGuard.shouldCancel(marks)) {
                    Decision.DENY
                } else {
                    movement.evaluateHead(base = block, head = head)
                }
            }
        }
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

    private fun emptyReturn(event: BlockPistonRetractEvent): Boolean {
        if (event.blocks.isNotEmpty()) {
            return false
        }

        return movement.extending(base = event.block, head = event.block.getRelative(event.direction))
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun finishPistonRetractDispatch(event: BlockPistonRetractEvent) {
        if (!emptyReturn(event)) {
            movement.finish(event, event.blocks)
        }

        restorations.remove(event)?.reserve(pending, event)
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
        restorations[event] =
            Restoration(
                piston = piston,
                head = head,
                capturedBase = capturedBase,
                capturedHead = capturedHead,
                base = base,
                restoredHead = restoredHead,
            )
    }

    private class Restoration(
        private val piston: Block,
        private val head: Block,
        private val capturedBase: BlockData,
        private val capturedHead: BlockData,
        private val base: Piston,
        private val restoredHead: PistonHead,
    ) {
        fun reserve(
            pending: PendingBlockChanges,
            event: BlockPistonRetractEvent,
        ) {
            pending.restoreAfterDispatch(listOf(piston, head)) {
                if (event.isCancelled && piston.isBlockChunkLoaded() && head.isBlockChunkLoaded()) {
                    restoreUnchangedActuator()
                }
            }
        }

        private fun restoreUnchangedActuator() {
            if (piston.blockData != capturedBase || head.blockData != capturedHead) {
                return
            }

            piston.setBlockData(base, false)

            if (capturedHead.material.isAir) {
                head.setBlockData(restoredHead, false)
            }
        }
    }
}

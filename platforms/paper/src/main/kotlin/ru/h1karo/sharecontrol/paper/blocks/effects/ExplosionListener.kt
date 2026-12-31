// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks.effects

import org.bukkit.World
import org.bukkit.block.Block
import org.bukkit.entity.Creeper
import org.bukkit.entity.TNTPrimed
import org.bukkit.event.Cancellable
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.block.BlockExplodeEvent
import org.bukkit.event.entity.EntityExplodeEvent
import ru.h1karo.sharecontrol.core.blocks.actions.BlockEffectGuard
import ru.h1karo.sharecontrol.core.blocks.actions.DestructionPlan
import ru.h1karo.sharecontrol.paper.blocks.position.position

internal class ExplosionListener(
    private val origins: BlockEffectOriginReader,
) : Listener {
    // Paper consumes the mutable list after dispatch, including additions from HIGHEST.
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onBlockExplode(event: BlockExplodeEvent) {
        // A bed or anchor may already have consumed the source before dispatch.
        val source = event.explodedBlockState
        if (source.type.isAir) {
            filterBlast(event, event.block.world, event.blockList())
        } else {
            event.isCancelled = BlockEffectGuard.shouldCancel(origins.readWithinHeight(event.blockList()))
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onEntityExplode(event: EntityExplodeEvent) {
        val source = event.entity
        if (source is TNTPrimed || source is Creeper) {
            filterBlast(event, event.location.world, event.blockList())
        } else {
            event.isCancelled = BlockEffectGuard.shouldCancel(origins.readWithinHeight(event.blockList()))
        }
    }

    private fun filterBlast(
        event: Cancellable,
        world: World,
        blocks: MutableList<Block>,
    ) {
        if (blocks.any { it.world != world }) {
            event.isCancelled = true
            return
        }

        val candidates = blocks.associate { it.position() to origins.readCandidate(it) }
        val plan = DestructionPlan.decide(candidates)
        if (plan != null && plan.preserved.isNotEmpty()) {
            try {
                blocks.removeIf { it.position() in plan.preserved }
            } catch (_: UnsupportedOperationException) {
                event.isCancelled = true
                return
            }
        }

        event.isCancelled = plan == null
    }
}

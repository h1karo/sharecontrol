// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks.movement

import org.bukkit.block.Block
import org.bukkit.event.block.BlockPistonEvent
import org.bukkit.event.block.BlockPistonExtendEvent
import ru.h1karo.sharecontrol.core.blocks.actions.PlanBlockMovement
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatches
import ru.h1karo.sharecontrol.paper.blocks.changes.reservations.PendingBlockLookup
import ru.h1karo.sharecontrol.paper.blocks.movement.PistonMovementSafety.Decision
import ru.h1karo.sharecontrol.paper.blocks.movement.journal.MovementIntent
import ru.h1karo.sharecontrol.paper.blocks.movement.journal.MovementJournal
import ru.h1karo.sharecontrol.paper.blocks.position.chunkPosition
import ru.h1karo.sharecontrol.paper.blocks.position.isLoaded
import ru.h1karo.sharecontrol.paper.blocks.position.position
import ru.h1karo.sharecontrol.paper.config.PluginSettings
import java.util.IdentityHashMap
import java.util.logging.Level
import java.util.logging.Logger

internal class PistonMovement(
    batches: BlockMarkBatches,
    pending: PendingBlockLookup,
    private val journal: MovementJournal,
    private val settings: PluginSettings,
    private val logger: Logger,
) {
    private val supports = PistonMovementSafety(batches, pending)
    private val input = PistonInput(batches, pending, supports)
    private val attempts = IdentityHashMap<BlockPistonEvent, MovementIntent>()

    fun extending(
        base: Block,
        head: Block,
    ): Boolean {
        val chunk = chunkPosition(base.position())
        if (chunkPosition(head.position()) != chunk || !base.world.isLoaded(chunk)) {
            return false
        }

        return journal.extending(base = base.position(), head = head.position(), baseData = base.blockData.asString)
    }

    fun capture(
        event: BlockPistonEvent,
        blocks: List<Block>,
    ) {
        val intent = plan(event, blocks)
        if (intent == null) {
            event.isCancelled = true
        } else {
            attempts[event] = intent
        }
    }

    fun finish(
        event: BlockPistonEvent,
        blocks: List<Block>,
    ) {
        val intent = attempts.remove(event)
        if (event.isCancelled) {
            return
        }

        val current = if (intent == null) null else plan(event, blocks)
        if (intent == null || current != intent) {
            event.isCancelled = true
            return
        }

        val marked = intent.before.values.any { it.mark != null }
        if (marked) {
            try {
                journal.begin(event.block.chunk, intent)
            } catch (_: MovementJournal.BeginFailure) {
                event.isCancelled = true
            }
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private fun plan(
        event: BlockPistonEvent,
        blocks: List<Block>,
    ): MovementIntent? =
        try {
            val base = event.block
            val extending = event is BlockPistonExtendEvent
            val observation = input.capture(base, event.direction, extending, blocks) ?: return null
            val rules = settings.current.worlds.resolve(base.world.name)
            val movement =
                PlanBlockMovement.decide(observation.snapshot, observation.materials, observation.transfers, rules)
                    ?: return null
            observation.motion.intent(observation.affected, observation.transfers, movement)
        } catch (failure: RuntimeException) {
            logger.log(Level.WARNING, "Cannot validate piston at ${event.block.location}.", failure)
            null
        }

    // A sticky head can disappear without a retract event. Check its supports before physics.
    fun evaluateHead(
        base: Block,
        head: Block,
    ): Decision = supports.evaluateNeighbors(head, setOf(base, head), marked = false)
}

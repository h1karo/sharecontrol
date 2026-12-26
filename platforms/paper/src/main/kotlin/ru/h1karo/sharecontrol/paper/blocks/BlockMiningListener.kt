// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks

import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.block.BlockBreakEvent
import org.bukkit.event.block.BlockDropItemEvent
import ru.h1karo.sharecontrol.core.access.ActionAccessResult
import ru.h1karo.sharecontrol.core.blocks.BlockBreakDecision
import ru.h1karo.sharecontrol.core.blocks.BlockBreakResult
import ru.h1karo.sharecontrol.core.blocks.BlockMark
import ru.h1karo.sharecontrol.core.blocks.BlockMarkReadResult
import ru.h1karo.sharecontrol.core.blocks.BlockMarks
import ru.h1karo.sharecontrol.core.blocks.BlockPermissions
import ru.h1karo.sharecontrol.core.blocks.BlockPosition
import ru.h1karo.sharecontrol.core.blocks.InspectBlockMark
import ru.h1karo.sharecontrol.core.context.PlayerMode
import ru.h1karo.sharecontrol.messages.Message
import ru.h1karo.sharecontrol.paper.access.PaperAccess
import ru.h1karo.sharecontrol.paper.config.PluginSettings
import ru.h1karo.sharecontrol.paper.event.profiles.ProfileActionGuard
import ru.h1karo.sharecontrol.paper.worldpolicy.RulesMessages

@Suppress("LongParameterList")
internal class BlockMiningListener(
    private val settings: PluginSettings,
    private val access: PaperAccess,
    marks: BlockMarks,
    private val pending: PendingBlockChanges,
    private val markCleanup: BlockMarkCleanup,
    private val eventMessages: BlockEventMessages,
    private val actions: ProfileActionGuard,
) : Listener {
    private val inspectBlockMark = InspectBlockMark(marks)
    private val dismantles = mutableMapOf<BlockPosition, Dismantle>()
    private val veto = BlockEventVeto()

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onBreak(event: BlockBreakEvent) {
        var denial: Message? = null
        veto.apply(event, { !actions.blocks(event.player) && permitsBreak(event) { denial = it } }) {
            denial?.let { eventMessages.sendNotice(event.player, it) }
        }
    }

    private fun permitsBreak(
        event: BlockBreakEvent,
        onDenied: (Message) -> Unit,
    ): Boolean {
        val block = event.block
        if (pending.contains(block)) {
            return false
        }

        val snapshot = settings.current
        val rules = snapshot.resolve(block.world.name)
        val position = block.position()
        val mode = PlayerMode.valueOf(event.player.gameMode.name)
        val mark = inspectBlockMark(position, block.type.key.key)
        val bypass =
            snapshot.creativeAdmissionEnabled &&
                mark is BlockMarkReadResult.Marked &&
                access.check(event.player, BlockPermissions.BYPASS_PROTECTION) == ActionAccessResult.Allowed
        return when (BlockBreakDecision.decide(mode, rules, mark, bypass)) {
            BlockBreakResult.Vanilla -> {
                true
            }

            BlockBreakResult.Protected -> {
                onDenied(RulesMessages.protectedBreak())
                false
            }

            BlockBreakResult.DismantleWithoutRewards -> {
                dismantle(event, (mark as BlockMarkReadResult.Marked).mark)
            }
        }
    }

    private fun dismantle(
        event: BlockBreakEvent,
        mark: BlockMark,
    ): Boolean {
        event.isDropItems = false
        event.expToDrop = 0

        val block = event.block
        val position = block.position()
        val attempt = Dismantle(event)
        val queued =
            markCleanup.queue(block, mark) {
                dismantles.remove(position, attempt)
                attempt.removalConfirmed && !event.isCancelled
            }
        if (queued) {
            dismantles[position] = attempt
        }

        return queued
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun finishBreakDispatch(event: BlockBreakEvent) {
        actions.veto(event.player, event)
        var denial: Message? = null
        if (!veto.finish(event, { permitsBreak(event) { denial = it } }) {
                denial?.let { eventMessages.sendNotice(event.player, it) }
            }
        ) {
            return
        }

        val attempt = dismantles[event.block.position()]?.takeIf { it.event === event } ?: return

        // Paper 26.3 consumes the flags after dispatch and only calls BlockDropItemEvent
        // when dropItems is true, even for an empty drop list. Arm that completion callback
        // after writable listeners, then cancel its item delivery below.
        attempt.awaitingDrops = true
        event.isDropItems = true
        event.expToDrop = 0
    }

    @EventHandler(priority = EventPriority.LOWEST)
    fun observeRemoval(event: BlockDropItemEvent) {
        val attempt = dismantleFor(event) ?: return
        // Paper has completed the accepted break at this position. Another listener may
        // have transformed the block before removal or refilled it afterwards. Cleanup
        // compares the original record revision, independently of both material values.
        attempt.removalConfirmed = true
        event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun suppressDrops(event: BlockDropItemEvent) {
        val attempt = dismantleFor(event) ?: return
        // Paper has removed the block but has yet to spawn its captured drops and award XP.
        event.isCancelled = true
        attempt.event.expToDrop = 0
        attempt.awaitingDrops = false
    }

    private fun dismantleFor(event: BlockDropItemEvent): Dismantle? =
        dismantles[event.block.position()]?.takeIf { attempt ->
            attempt.awaitingDrops && attempt.event.player.uniqueId == event.player.uniqueId
        }

    private class Dismantle(
        val event: BlockBreakEvent,
    ) {
        var awaitingDrops: Boolean = false
        var removalConfirmed: Boolean = false
    }
}

// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks

import com.destroystokyo.paper.event.block.BlockDestroyEvent
import org.bukkit.Material
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.block.BlockBreakEvent
import org.bukkit.event.block.BlockDropItemEvent
import ru.h1karo.sharecontrol.core.access.ActionAccessResult
import ru.h1karo.sharecontrol.core.blocks.actions.BlockBreakDecision
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMark
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarkReadResult
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarks
import ru.h1karo.sharecontrol.core.blocks.marks.BlockPosition
import ru.h1karo.sharecontrol.core.blocks.marks.edit.InspectBlockMark
import ru.h1karo.sharecontrol.core.blocks.policy.BlockPermissions
import ru.h1karo.sharecontrol.messages.Message
import ru.h1karo.sharecontrol.paper.access.PaperAccess
import ru.h1karo.sharecontrol.paper.blocks.changes.PendingBlockChanges
import ru.h1karo.sharecontrol.paper.blocks.position.position
import ru.h1karo.sharecontrol.paper.config.PluginSettings
import ru.h1karo.sharecontrol.paper.context.playerMode
import ru.h1karo.sharecontrol.paper.event.profiles.access.ProfileActionGuard
import ru.h1karo.sharecontrol.paper.event.profiles.access.ProfileInventoryUses
import ru.h1karo.sharecontrol.paper.worldpolicy.RulesMessages

@Suppress("LongParameterList")
internal class BlockMiningListener(
    private val settings: PluginSettings,
    private val access: PaperAccess,
    marks: BlockMarks,
    private val pending: PendingBlockChanges,
    private val beds: BedBlockMining,
    private val eventMessages: BlockEventMessages,
    private val actions: ProfileActionGuard,
    private val inventoryUses: ProfileInventoryUses,
) : Listener {
    private val inspectBlockMark = InspectBlockMark(marks)
    private val markCleanup = BlockMarkCleanup(eventMessages.logger, marks, pending)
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
    ): Boolean =
        when {
            pending.contains(event.block) -> false
            event.block.type == Material.WHITE_BED -> permitsBedBreak(event, onDenied)
            else -> permitsSingleBreak(event, onDenied)
        }

    private fun permitsSingleBreak(
        event: BlockBreakEvent,
        onDenied: (Message) -> Unit,
    ): Boolean {
        val block = event.block
        val mark = inspectBlockMark(block.position(), block.type.key.key)
        return when (val decision = decide(event, mark)) {
            BlockBreakDecision.Result.Vanilla -> {
                true
            }

            BlockBreakDecision.Result.Protected -> {
                onDenied(RulesMessages.protectedBreak())
                false
            }

            is BlockBreakDecision.Result.DismantleWithoutRewards -> {
                dismantle(event, decision.mark)
            }
        }
    }

    private fun permitsBedBreak(
        event: BlockBreakEvent,
        onDenied: (Message) -> Unit,
    ): Boolean =
        when (val bed = beds.inspect(event.block)) {
            BedRead.Unmarked -> {
                true
            }

            BedRead.Unavailable -> {
                onDenied(RulesMessages.protectedBreak())
                false
            }

            is BedRead.Marked -> {
                val decision = decide(event, BlockMarkReadResult.Marked(bed.mark))
                if (decision is BlockBreakDecision.Result.DismantleWithoutRewards) {
                    dismantle(event, decision.mark, bed)
                } else {
                    onDenied(RulesMessages.protectedBreak())
                    false
                }
            }
        }

    private fun decide(
        event: BlockBreakEvent,
        mark: BlockMarkReadResult,
    ): BlockBreakDecision.Result {
        val snapshot = settings.current.worlds
        val rules = snapshot.resolve(event.block.world.name)
        val mode = event.player.gameMode.playerMode()
        val protectedMark = snapshot.creativeAdmissionEnabled && mark is BlockMarkReadResult.Marked
        val bypass =
            if (protectedMark) {
                val result = access.checkAndReportFailure(event.player, BlockPermissions.BYPASS_PROTECTION)
                result == ActionAccessResult.Allowed
            } else {
                false
            }
        return BlockBreakDecision.decide(mode, rules, mark, bypass)
    }

    private fun dismantle(
        event: BlockBreakEvent,
        mark: BlockMark,
        bed: BedRead.Marked? = null,
    ): Boolean {
        event.isDropItems = false
        event.expToDrop = 0

        val block = event.block
        val position = block.position()
        val attempt = Dismantle(event, bed)
        return pending.handleReservationFailure(onFailure = { false }) {
            if (bed == null) {
                markCleanup.queue(block, mark) {
                    dismantles.remove(position, attempt)
                    attempt.removalConfirmed && !event.isCancelled
                }
            } else {
                beds.queue(bed) {
                    dismantles.remove(position, attempt)
                    event.isCancelled || beds.finish(bed, mark, attempt.removalConfirmed)
                }
            }

            dismantles[position] = attempt
            true
        }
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

        // Paper can still damage the tool and deliver drops after the accepted break.
        inventoryUses.begin(event.player)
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
        // A vetoed neighbor update can leave the other half intact. A listener registered
        // earlier at LOWEST may already have refilled an authorized removal with identical data.
        val bed = attempt.bed
        attempt.removalConfirmed =
            bed == null || attempt.counterpartRemovalAccepted || bed.structure.counterpart.type != Material.WHITE_BED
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

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun guardBedDestruction(event: BlockDestroyEvent) {
        val block = event.block
        val structure = BedStructure.discover(block) ?: return
        val primary = structure.counterpart
        val attempt = dismantles[primary.position()]
        val expected = attempt?.bed?.structure?.counterpart == block
        if (attempt != null && expected && primary.type.isAir) {
            // The authorized break already removed the primary half and is updating its neighbor.
            if (attempt.awaitingDrops && !attempt.event.isCancelled) {
                attempt.counterpartRemovalAccepted = true
                event.setWillDrop(false)
                event.expToDrop = 0
                return
            }
        }

        if (!beds.mayAffectUnmarkedBed(block)) {
            event.isCancelled = true
        }
    }

    private fun dismantleFor(event: BlockDropItemEvent): Dismantle? =
        dismantles[event.block.position()]?.takeIf { attempt ->
            attempt.awaitingDrops && attempt.event.player.uniqueId == event.player.uniqueId
        }

    private class Dismantle(
        val event: BlockBreakEvent,
        val bed: BedRead.Marked?,
    ) {
        var awaitingDrops: Boolean = false
        var counterpartRemovalAccepted: Boolean = false
        var removalConfirmed: Boolean = false
    }
}

// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks.mining

import com.destroystokyo.paper.event.block.BlockDestroyEvent
import org.bukkit.Material
import org.bukkit.block.Block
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
import ru.h1karo.sharecontrol.paper.access.PaperAccess
import ru.h1karo.sharecontrol.paper.blocks.beds.BedOriginReader
import ru.h1karo.sharecontrol.paper.blocks.beds.BedStructure
import ru.h1karo.sharecontrol.paper.blocks.changes.events.BlockActionDeniedException
import ru.h1karo.sharecontrol.paper.blocks.changes.events.BlockEventMessages
import ru.h1karo.sharecontrol.paper.blocks.changes.events.BlockEventVeto
import ru.h1karo.sharecontrol.paper.blocks.changes.recovery.BlockMarkCleanup
import ru.h1karo.sharecontrol.paper.blocks.changes.reservations.PendingBlockChanges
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
    private val beds: BedOriginReader,
    private val mining: BedBlockMining,
    private val markCleanup: BlockMarkCleanup,
    private val eventMessages: BlockEventMessages,
    private val actions: ProfileActionGuard,
    private val inventoryUses: ProfileInventoryUses,
) : Listener {
    private val inspectBlockMark = InspectBlockMark(marks)
    private val dismantles = mutableMapOf<BlockPosition, Dismantle>()
    private val veto = BlockEventVeto()

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onBreak(event: BlockBreakEvent) {
        veto.apply(event, { eventMessages.sendNotice(event.player, it) }) {
            if (actions.blocks(event.player)) {
                throw BlockActionDeniedException()
            }

            prepareBreak(event)
        }
    }

    /** Authorize the break and reserve any required cleanup, or throw [BlockActionDeniedException]. */
    private fun prepareBreak(event: BlockBreakEvent) {
        if (pending.contains(event.block)) {
            throw BlockActionDeniedException()
        }

        if (event.block.type == Material.WHITE_BED) {
            prepareBedBreak(event)
            return
        }

        val block = event.block
        val mark = inspectBlockMark(block.position(), block.type.key.key)
        when (val decision = evaluateBreak(event, mark)) {
            BlockBreakDecision.Result.Vanilla -> Unit
            BlockBreakDecision.Result.Protected -> throw BlockActionDeniedException(RulesMessages.protectedBreak())
            is BlockBreakDecision.Result.DismantleWithoutRewards -> dismantle(event, decision.mark)
        }
    }

    private fun prepareBedBreak(event: BlockBreakEvent) {
        when (val bed = beds.inspect(event.block)) {
            BedOriginReader.Result.Unmarked -> {
                return
            }

            BedOriginReader.Result.Unavailable -> {
                throw BlockActionDeniedException(RulesMessages.protectedBreak())
            }

            is BedOriginReader.Result.Marked -> {
                val attempt = mining.prepare(bed)
                val decision = evaluateBreak(event, BlockMarkReadResult.Marked(bed.mark))
                if (decision !is BlockBreakDecision.Result.DismantleWithoutRewards) {
                    throw BlockActionDeniedException(RulesMessages.protectedBreak())
                }

                dismantle(event, decision.mark, attempt)
            }
        }
    }

    private fun evaluateBreak(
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

    /** Suppress rewards and queue one attempt, or throw [BlockActionDeniedException] on reservation failure. */
    private fun dismantle(
        event: BlockBreakEvent,
        mark: BlockMark,
        bed: BedBlockMining.Attempt? = null,
    ) {
        val attempt = Dismantle(event, bed)
        attempt.suppressRewards()
        val block = event.block
        val position = block.position()
        pending.handleReservationFailure(onFailure = { throw BlockActionDeniedException() }) {
            if (bed == null) {
                markCleanup.queue(block, mark) {
                    dismantles.remove(position, attempt)
                    attempt.confirmed()
                }
            } else {
                bed.reserve {
                    dismantles.remove(position, attempt)
                    attempt.settleBed(mark)
                }
            }

            dismantles[position] = attempt
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun finishBreakDispatch(event: BlockBreakEvent) {
        actions.veto(event.player, event)
        val accepted = veto.finish(event, { eventMessages.sendNotice(event.player, it) }) { prepareBreak(event) }
        if (!accepted) {
            return
        }

        // Paper can still damage the tool and deliver drops after the accepted break.
        inventoryUses.begin(event.player)
        val attempt = dismantles[event.block.position()]?.takeIf { it.event === event } ?: return

        attempt.armDrops()
    }

    @EventHandler(priority = EventPriority.LOWEST)
    fun observeRemoval(event: BlockDropItemEvent) {
        val attempt = findDismantle(event) ?: return
        attempt.observeRemoval(event)
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun suppressDrops(event: BlockDropItemEvent) {
        val attempt = findDismantle(event) ?: return
        attempt.suppressDrops(event)
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun guardBedDestruction(event: BlockDestroyEvent) {
        val block = event.block
        val structure = BedStructure.find(block) ?: return
        val primary = structure.counterpart
        val attempt = dismantles[primary.position()]
        val expected = attempt?.counterpart == block

        if (attempt != null && expected && primary.type.isAir) {
            // The authorized break already removed the primary half and is updating its neighbor.
            if (attempt.awaitingDrops && !attempt.event.isCancelled) {
                attempt.acceptCounterpart(event)
                return
            }
        }

        val access = beds.evaluateUnmarkedAccess(block)
        if (access == BedOriginReader.Access.DENIED) {
            event.isCancelled = true
        }
    }

    private fun findDismantle(event: BlockDropItemEvent): Dismantle? =
        dismantles[event.block.position()]?.takeIf { attempt ->
            attempt.awaitingDrops && attempt.event.player.uniqueId == event.player.uniqueId
        }

    private class Dismantle(
        val event: BlockBreakEvent,
        private val bed: BedBlockMining.Attempt?,
    ) {
        val counterpart: Block? get() = bed?.counterpart
        var awaitingDrops = false
            private set
        private var counterpartRemovalAccepted = false
        private var removalConfirmed = false

        fun suppressRewards() {
            event.isDropItems = false
            event.expToDrop = 0
        }

        // Paper only sends BlockDropItemEvent when dropItems is true, even for an empty list.
        fun armDrops() {
            awaitingDrops = true
            event.isDropItems = true
            event.expToDrop = 0
        }

        fun acceptCounterpart(destroy: BlockDestroyEvent) {
            counterpartRemovalAccepted = true
            destroy.setWillDrop(false)
            destroy.expToDrop = 0
        }

        fun observeRemoval(drops: BlockDropItemEvent) {
            // An earlier LOWEST listener may already have refilled an authorized removal with identical data.
            removalConfirmed = bed == null || counterpartRemovalAccepted || bed.counterpart.type != Material.WHITE_BED
            drops.isCancelled = true
        }

        fun suppressDrops(drops: BlockDropItemEvent) {
            drops.isCancelled = true
            event.expToDrop = 0
            awaitingDrops = false
        }

        fun confirmed(): Boolean = removalConfirmed && !event.isCancelled

        fun settleBed(mark: BlockMark): Boolean {
            if (event.isCancelled) {
                return true
            }

            return checkNotNull(bed).settle(mark, removalConfirmed)
        }
    }
}

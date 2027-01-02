// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks.placement.items

import org.bukkit.Material
import org.bukkit.entity.Player
import org.bukkit.event.block.BlockMultiPlaceEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.ItemStack
import ru.h1karo.sharecontrol.core.profiles.ProfileMode
import ru.h1karo.sharecontrol.core.profiles.inventory.ItemData
import ru.h1karo.sharecontrol.paper.blocks.beds.refunds.PendingBedRefund
import ru.h1karo.sharecontrol.paper.blocks.beds.refunds.SaveBedRefund
import ru.h1karo.sharecontrol.paper.blocks.diagnostics.MarkStorageDiagnostics
import ru.h1karo.sharecontrol.paper.blocks.position.position
import java.util.UUID
import java.util.logging.Logger

/** Paper 26.3 applies the staged debit only if dispatch left the original stack unchanged. */
@Suppress("LongParameterList")
internal class BedPlacementRefund private constructor(
    val id: UUID,
    private val checks: PlacementItemChecks,
    private val playerId: UUID,
    private val mainHandSlot: Int?,
    private val liveStack: ItemStack,
    private val beforeUse: ItemStack,
    private val debitItem: ItemStack,
    private val earlyDebit: Boolean,
) {
    private var debit: PendingBedRefund? = null
    private var queued = false
    private var owner: ProfileMode? = null
    private var vetoMarks: (() -> Boolean)? = null

    val consumed: Boolean get() = debit != null

    fun watchBedMarks(unchanged: () -> Boolean) {
        vetoMarks = unchanged
    }

    /** Transfer the one post-dispatch check to the tick and shutdown owner. */
    fun takeVetoCheck(
        event: BlockMultiPlaceEvent,
        logger: Logger,
        vetoed: Boolean,
    ): (() -> Boolean)? {
        val marksUnchanged = vetoMarks
        vetoMarks = null

        // A detached debit can outlive a late veto. An earlier veto may have skipped reservation entirely.
        if (!consumed || (!vetoed && marksUnchanged == null)) {
            return null
        }

        val states = event.replacedBlockStates.map { it.block to it.blockData }
        val positions = states.map { it.first.position() }
        val pair = positions.size == 2 && positions.first() != positions.last()
        val complete = if (earlyDebit) pair && marksUnchanged != null else states.isNotEmpty()
        val reference = "Bed rollback $id for $playerId at $positions"
        return confirm@{
            // A final approval belongs to multipart settlement, even if an earlier listener saw a veto.
            if (!event.isCancelled && event.canBuild()) {
                return@confirm false
            }

            val result =
                runCatching {
                    val restored = complete && states.all { (block, previous) -> block.blockData == previous }
                    restored && marksUnchanged?.invoke() != false
                }
            val restored = result.getOrDefault(false)
            reportVeto(logger, reference, restored, result.exceptionOrNull())
            restored
        }
    }

    private fun reportVeto(
        logger: Logger,
        reference: String,
        restored: Boolean,
        failure: Throwable?,
    ) {
        if (restored) {
            // A logging callback must not interrupt publication or the rest of the tick.
            runCatching { logger.info("$reference (cancelled placement).") }
        } else {
            val operation = "confirm $reference. Check the saved debit before recovery"
            MarkStorageDiagnostics().report(logger, operation, failure)
        }
    }

    fun expectsDebit(event: BlockMultiPlaceEvent): Boolean {
        // Switching the selected hotbar slot does not detach the receiver from its original slot.
        val inventory = event.player.inventory
        val stack = if (mainHandSlot == null) inventory.itemInOffHand else inventory.getItem(mainHandSlot)
        if (earlyDebit) {
            return true
        }

        return liveStack == beforeUse && stack != null && checks.isSameNativeStack(liveStack, stack)
    }

    fun recordEarlyDebit(
        player: Player,
        refunds: SaveBedRefund,
    ) {
        if (earlyDebit) {
            observeItemUse(player, refunds)
        }
    }

    fun observeItemUse(
        player: Player,
        refunds: SaveBedRefund,
    ) {
        if (debit != null) {
            return
        }

        // Physics can change the count again between the debit and USE_ITEM.
        val item = ItemData(debitItem.asOne().serializeAsBytes())
        val refund = PendingBedRefund(id = id, playerId = playerId, mainHandSlot, owner, item)
        try {
            refunds.record(player, refund)
        } catch (_: SaveBedRefund.DebitFailure) {
            return
        }

        debit = refund
    }

    fun committed(refunds: SaveBedRefund) {
        debit?.let(refunds::committed)
    }

    fun bindStagedProfile(profile: ProfileMode?) {
        if (!earlyDebit) {
            owner = profile
        }
    }

    /**
     * Publish at most one recorded debit. An attempt without a debit needs no credit.
     * @throws SaveBedRefund.Conflict on conflicting evidence.
     * @throws SaveBedRefund.PublicationFailure if the queue cannot confirm publication.
     */
    fun enqueueIfConsumed(refunds: SaveBedRefund) {
        val refund = debit ?: return
        if (queued) {
            return
        }

        refunds.enqueue(refund)
        queued = true
    }

    companion object {
        fun capture(
            event: BlockMultiPlaceEvent,
            interaction: BedInteraction?,
            checks: PlacementItemChecks,
        ): BedPlacementRefund? {
            val stack = event.itemInHand
            val initial = if (interaction == null) stack.clone() else interaction.findDebitItem(event)
            val player = event.player
            // A listener can replace the hand with another material. Paper still places the white
            // bed from the receiver but consumes the item from the detached context.
            val detached = interaction?.detached == true
            val wrongReceiver = !detached && initial?.type != Material.WHITE_BED
            if (initial == null || initial.isEmpty || wrongReceiver) {
                return null
            }

            val slot =
                interaction?.mainHandSlot ?: player.inventory.heldItemSlot.takeIf { event.hand == EquipmentSlot.HAND }
            val refund =
                BedPlacementRefund(
                    playerId = player.uniqueId,
                    mainHandSlot = slot,
                    liveStack = interaction?.receiver ?: stack,
                    beforeUse = interaction?.beforeUse ?: initial,
                    debitItem = initial,
                    earlyDebit = detached,
                    id = UUID.randomUUID(),
                    checks = checks,
                )
            if (detached) {
                refund.owner = interaction.debitProfile
            }

            return refund
        }
    }
}

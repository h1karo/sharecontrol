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

    val consumed: Boolean get() = debit != null

    fun cancelledRollback(
        event: BlockMultiPlaceEvent,
        logger: Logger,
    ): () -> Boolean {
        // Paper reverts a cancelled placement only after all event listeners return.
        val states = event.replacedBlockStates.toList()
        val reference = "Bed rollback $id for $playerId at ${states.map { it.block.position() }}"
        val diagnostics = MarkStorageDiagnostics()
        return {
            val vetoed = event.isCancelled || !event.canBuild()
            val result =
                runCatching {
                    vetoed && states.isNotEmpty() && states.all { it.block.blockData == it.blockData }
                }
            val restored = result.getOrDefault(false)
            if (restored) {
                diagnostics.warnRetry(logger, "$reference (cancelled placement).")
            } else {
                val operation = "confirm $reference. Check the saved debit before recovery"
                diagnostics.report(logger, operation, result.exceptionOrNull())
            }

            restored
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
            val initial = interaction?.debitItem ?: stack.clone()
            val player = event.player
            // A listener can replace the hand with another material. Paper still places the white
            // bed from the receiver but consumes the item from the detached context.
            val detached = interaction?.detached == true
            if (initial.isEmpty || (!detached && initial.type != Material.WHITE_BED)) {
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

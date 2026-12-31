// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks.beds.refunds.processing

import org.bukkit.NamespacedKey
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.PlayerInventory
import org.bukkit.persistence.PersistentDataContainer
import org.bukkit.persistence.PersistentDataType
import org.bukkit.plugin.java.JavaPlugin
import ru.h1karo.sharecontrol.paper.blocks.beds.refunds.PendingBedRefund
import ru.h1karo.sharecontrol.paper.blocks.beds.refunds.codec.BedRefundReceiptCodec
import ru.h1karo.sharecontrol.paper.blocks.beds.refunds.storage.BedRefundEvidence
import ru.h1karo.sharecontrol.paper.blocks.beds.refunds.storage.BedRefundEvidence.Debit
import ru.h1karo.sharecontrol.paper.blocks.beds.refunds.storage.BedRefundLog
import ru.h1karo.sharecontrol.paper.blocks.beds.refunds.storage.BedRefundSaves.Reads
import ru.h1karo.sharecontrol.paper.storage.profiles.SavedPlayerEvidence.SavedMarker
import java.lang.ref.WeakReference
import java.util.UUID

/** Applies a single inventory credit. A receipt can outlive external debt deletion or a restart. */
internal class BedRefundDelivery(
    private val plugin: JavaPlugin,
    private val evidence: BedRefundEvidence,
    private val log: BedRefundLog,
) {
    private val decoded = mutableMapOf<UUID, ItemStack>()
    private val rollbacks = mutableMapOf<UUID, Rollback>()
    private val interruptedRollbacks = mutableSetOf<UUID>()

    enum class Result {
        CONFIRMED,
        FULL,
        DEFERRED,
    }

    fun attempt(
        reads: Reads,
        refund: PendingBedRefund,
        player: Player,
        external: Boolean,
    ): Result = Attempt(reads, refund, player).run(external)

    fun complete(
        id: UUID,
        player: Player,
    ) {
        decoded.remove(id)
        rollbacks.remove(id)
        evidence.clear(player, id)
        player.persistentDataContainer.remove(receiptKey(id))
    }

    private inner class Attempt(
        private val reads: Reads,
        private val refund: PendingBedRefund,
        private val player: Player,
    ) {
        fun run(external: Boolean): Result {
            val key = receiptKey(refund.id)
            return when {
                refund.id in interruptedRollbacks -> Result.DEFERRED
                player.persistentDataContainer.has(key) -> inspectReceipt(key, external)
                else -> prepareCredit(key, external)
            }
        }

        private fun inspectReceipt(
            key: NamespacedKey,
            external: Boolean,
        ): Result {
            val debit = evidence.inspectDebit(reads, player, refund, external)
            return when (debit) {
                Debit.VERIFIED -> reconcileReceipt(key)
                Debit.UNVERIFIED -> Result.DEFERRED
            }
        }

        private fun prepareCredit(
            key: NamespacedKey,
            external: Boolean,
        ): Result {
            val item = cacheItem()
            val credit = findCredit(refund.mainHandSlot, player.inventory, item) ?: return Result.FULL
            val debit = evidence.inspectDebit(reads, player, refund, external)
            return when (debit) {
                Debit.VERIFIED -> processCredit(key, credit)
                Debit.UNVERIFIED -> Result.DEFERRED
            }
        }

        private fun cacheItem(): ItemStack = decoded.getOrPut(refund.id) { decodeItem(refund) }

        private fun reconcileReceipt(key: NamespacedKey): Result {
            val receipt = player.persistentDataContainer.get(key, PersistentDataType.BYTE_ARRAY)
            if (receipt == null || !BedRefundReceiptCodec.matches(refund, receipt)) {
                return Result.DEFERRED
            }

            val saved = reads.readAndCollectFailure(refund.playerId)
            val confirmed =
                when (val marker = saved.marker(key)) {
                    is SavedMarker.Available -> {
                        marker.bytes.contentEquals(receipt)
                    }

                    SavedMarker.Missing -> {
                        player.saveData()
                        val updated = reads.readAndCollectFailure(refund.playerId)
                        updated.contains(key, receipt)
                    }

                    SavedMarker.Unavailable -> {
                        false
                    }
                }
            return if (confirmed) Result.CONFIRMED else Result.DEFERRED
        }

        private fun processCredit(
            key: NamespacedKey,
            credit: SlotCredit,
        ): Result {
            val saved = reads.readAndCollectFailure(refund.playerId)
            return when (val marker = saved.marker(key)) {
                SavedMarker.Missing -> startCredit(key, credit)
                SavedMarker.Unavailable -> Result.DEFERRED
                is SavedMarker.Available -> resumeCredit(key, credit, marker.bytes)
            }
        }

        private fun resumeCredit(
            key: NamespacedKey,
            credit: SlotCredit,
            receipt: ByteArray,
        ): Result {
            val rollback = rollbacks[refund.id]
            if (rollback == null || rollback.player.get() !== player || !receipt.contentEquals(rollback.receipt)) {
                return Result.DEFERRED
            }

            // A save succeeded before confirmation failed. Persist the rollback before regranting.
            player.saveData()
            val updated = reads.readAndCollectFailure(refund.playerId)
            return if (updated.marker(key) == SavedMarker.Missing) startCredit(key, credit) else Result.DEFERRED
        }

        private fun startCredit(
            key: NamespacedKey,
            credit: SlotCredit,
        ): Result {
            rollbacks.remove(refund.id)
            return log.duringCredit { applyCredit(key, credit) }
        }

        @Suppress("TooGenericExceptionCaught")
        private fun applyCredit(
            key: NamespacedKey,
            credit: SlotCredit,
        ): Result {
            val receipt = BedRefundReceiptCodec.encode(refund, credit.slot)
            val records = player.persistentDataContainer

            // The final read belongs to this transaction until we know the rollback outcome.
            val problem =
                try {
                    records.set(key, PersistentDataType.BYTE_ARRAY, receipt)
                    player.inventory.setRefundSlot(credit.slot, credit.after)
                    player.saveData()
                    val snapshot = reads.readPrimary(refund.playerId)
                    if (snapshot.contains(key, receipt)) {
                        return Result.CONFIRMED
                    }

                    snapshot.failure
                } catch (failure: Throwable) {
                    failure
                }

            val recovery =
                try {
                    restore(records, key, credit, receipt)
                    null
                } catch (rollback: RuntimeException) {
                    rollback
                }

            reportFailure(problem = problem, recovery = recovery)
            return Result.DEFERRED
        }

        private fun reportFailure(
            problem: Throwable?,
            recovery: RuntimeException?,
        ) {
            if (problem != null && problem !is Exception) {
                if (recovery != null) {
                    problem.addSuppressed(recovery)
                }

                throw problem
            }

            val operation = "deliver bed refund " + refund.id
            if (problem is Exception) {
                reads.recordFailure(refund.playerId, problem, rollback = recovery, operation = operation)
            } else if (recovery != null) {
                reads.recordFailure(refund.playerId, recovery, operation = "restore bed refund " + refund.id)
            }
        }

        private fun restore(
            records: PersistentDataContainer,
            key: NamespacedKey,
            credit: SlotCredit,
            receipt: ByteArray,
        ) {
            // Keep the guard if either the slot or marker cannot be restored.
            interruptedRollbacks.add(refund.id)
            player.inventory.setRefundSlot(credit.slot, credit.before)
            records.remove(key)
            rollbacks[refund.id] = Rollback(WeakReference(player), receipt)
            interruptedRollbacks.remove(refund.id)
        }
    }

    private fun decodeItem(refund: PendingBedRefund): ItemStack {
        val item = ItemStack.deserializeBytes(refund.item.bytes())
        require(!item.isEmpty && item.amount == 1)
        return item
    }

    private fun receiptKey(id: UUID): NamespacedKey = NamespacedKey(plugin, "bed_refund_receipt_$id")

    private class Rollback(
        val player: WeakReference<Player>,
        val receipt: ByteArray,
    )

    private class SlotCredit(
        val slot: Int,
        val before: ItemStack?,
        val after: ItemStack,
    )

    private fun findCredit(
        mainHandSlot: Int?,
        inventory: PlayerInventory,
        item: ItemStack,
    ): SlotCredit? {
        val preferred = mainHandSlot ?: OFF_HAND
        val held = if (preferred == OFF_HAND) inventory.itemInOffHand else inventory.getItem(preferred)
        if (held?.isEmpty != false) {
            return SlotCredit(preferred, before = held?.clone(), after = item.clone())
        }

        val limit = minOf(item.maxStackSize, inventory.maxStackSize)
        return if (held.amount < limit && held.isSimilar(item)) {
            SlotCredit(preferred, before = held.clone(), after = held.clone().also { it.amount += 1 })
        } else {
            findStorageCredit(inventory, item)
        }
    }

    private fun findStorageCredit(
        inventory: PlayerInventory,
        item: ItemStack,
    ): SlotCredit? {
        val storage = inventory.storageContents
        val limit = minOf(item.maxStackSize, inventory.maxStackSize)
        val partial = storage.indexOfFirst { it != null && it.amount < limit && it.isSimilar(item) }
        if (partial >= 0) {
            val before = requireNotNull(storage[partial]).clone()
            val after = before.clone().also { it.amount += 1 }
            return SlotCredit(partial, before = before, after = after)
        }

        val empty = storage.indexOfFirst { it?.isEmpty != false }
        return if (empty >= 0) {
            SlotCredit(empty, before = storage[empty]?.clone(), after = item.clone())
        } else {
            null
        }
    }

    private fun PlayerInventory.setRefundSlot(
        slot: Int,
        item: ItemStack?,
    ) {
        if (slot == OFF_HAND) {
            setItemInOffHand(item)
        } else {
            setItem(slot, item)
        }
    }

    private companion object {
        const val OFF_HAND = -1
    }
}

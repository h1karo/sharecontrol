// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks.beds.refunds.processing

import org.bukkit.NamespacedKey
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.PlayerInventory
import org.bukkit.persistence.PersistentDataContainer
import org.bukkit.persistence.PersistentDataType
import ru.h1karo.sharecontrol.paper.blocks.beds.refunds.PendingBedRefund
import ru.h1karo.sharecontrol.paper.blocks.beds.refunds.codec.BedRefundReceiptCodec
import ru.h1karo.sharecontrol.paper.blocks.beds.refunds.codec.BedRefundRecordCodec
import ru.h1karo.sharecontrol.paper.blocks.beds.refunds.storage.BedRefundEvidence
import ru.h1karo.sharecontrol.paper.blocks.beds.refunds.storage.BedRefundEvidence.DebitCheck
import ru.h1karo.sharecontrol.paper.blocks.beds.refunds.storage.BedRefundLog
import ru.h1karo.sharecontrol.paper.blocks.beds.refunds.storage.BedRefundPlayerKeys
import ru.h1karo.sharecontrol.paper.blocks.beds.refunds.storage.BedRefundSaves.Reads
import ru.h1karo.sharecontrol.paper.storage.saves.SavedPlayerEvidence
import ru.h1karo.sharecontrol.paper.storage.saves.SavedPlayerEvidence.SavedMarker
import java.lang.ref.WeakReference

/** Applies a single inventory credit. A receipt can outlive external debt deletion or a restart. */
internal class BedRefundDelivery(
    private val keys: BedRefundPlayerKeys,
    private val evidence: BedRefundEvidence,
    private val log: BedRefundLog,
) {
    class State {
        private var item: ItemStack? = null
        var rollback: Rollback? = null

        fun getItem(refund: PendingBedRefund): ItemStack {
            val cached = item
            if (cached != null) {
                return cached
            }

            val decoded = ItemStack.deserializeBytes(refund.item.bytes())
            require(!decoded.isEmpty && decoded.amount == 1)
            item = decoded
            return decoded
        }
    }

    sealed interface Rollback {
        data object Interrupted : Rollback

        class Restored(
            val player: WeakReference<Player>,
            val receipt: ByteArray,
        ) : Rollback
    }

    sealed interface Result {
        class Confirmed(
            receipt: ByteArray,
        ) : Result {
            private val bytes = receipt.copyOf()

            fun matches(receipt: ByteArray?): Boolean = bytes.contentEquals(receipt)
        }

        /** A save invalidated the chosen slot and the caller's eligibility snapshot. */
        data object Recheck : Result

        data object Full : Result

        data object Deferred : Result
    }

    /** A repeated handoff can arrive after live cleanup but before the next player save. */
    fun alreadyPaid(
        saved: SavedPlayerEvidence,
        refund: PendingBedRefund,
    ): Boolean {
        val marker = saved.marker(keys.receipt(refund.id)) as? SavedMarker.Available ?: return false
        val bytes = BedRefundRecordCodec.encode(refund)
        val dueMatches =
            when (val due = saved.marker(keys.due(refund.id))) {
                SavedMarker.Missing -> true
                is SavedMarker.Available -> due.bytes.contentEquals(bytes)
                SavedMarker.Unavailable -> false
            }
        val clean = dueMatches && saved.marker(keys.legacy(refund.id)) == SavedMarker.Missing
        val matches = clean && saved.contains(keys.debit(refund.id), bytes)
        return matches && BedRefundReceiptCodec.matches(refund, marker.bytes)
    }

    fun attempt(
        reads: Reads,
        refund: PendingBedRefund,
        player: Player,
        external: Boolean,
        state: State,
    ): Result = Attempt(reads, refund, player, state).run(external)

    fun complete(
        refund: PendingBedRefund,
        player: Player,
        confirmed: Result.Confirmed,
    ) {
        val id = refund.id
        evidence.clear(player, refund)
        val data = player.persistentDataContainer
        val key = keys.receipt(id)
        if (data.has(key)) {
            check(confirmed.matches(data.get(key, PersistentDataType.BYTE_ARRAY))) { "Bed credit receipt changed" }
            data.remove(key)
            check(!data.has(key)) { "Bed credit receipt cleanup failed" }
        }
    }

    private inner class Attempt(
        private val reads: Reads,
        private val refund: PendingBedRefund,
        private val player: Player,
        private val state: State,
    ) {
        fun run(external: Boolean): Result {
            val key = keys.receipt(refund.id)
            return when {
                state.rollback == Rollback.Interrupted -> Result.Deferred
                player.persistentDataContainer.has(key) -> inspectReceipt(key, external)
                else -> prepareCredit(key, external)
            }
        }

        private fun inspectReceipt(
            key: NamespacedKey,
            external: Boolean,
        ): Result {
            val debit = evidence.findVerifiedDebit(reads, player, refund, external) ?: return Result.Deferred
            return reconcileReceipt(key, debit)
        }

        private fun prepareCredit(
            key: NamespacedKey,
            external: Boolean,
        ): Result {
            val item = state.getItem(refund)
            val credit = findCredit(refund.mainHandSlot, player.inventory, item) ?: return Result.Full
            val debit = evidence.findVerifiedDebit(reads, player, refund, external)
            return if (debit == null) Result.Deferred else processCredit(key, credit, debit)
        }

        private fun reconcileReceipt(
            key: NamespacedKey,
            debit: DebitCheck,
        ): Result {
            val receipt = player.persistentDataContainer.get(key, PersistentDataType.BYTE_ARRAY)
            if (receipt == null || !BedRefundReceiptCodec.matches(refund, receipt)) {
                return Result.Deferred
            }

            val confirmed =
                when (val marker = debit.saved.marker(key)) {
                    is SavedMarker.Available -> {
                        marker.bytes.contentEquals(receipt)
                    }

                    SavedMarker.Missing -> {
                        player.saveData()
                        val updated = reads.readAndCollectFailure(refund.playerId)
                        debit.matches(updated) && updated.contains(key, receipt)
                    }

                    SavedMarker.Unavailable -> {
                        false
                    }
                }
            return if (confirmed) Result.Confirmed(receipt) else Result.Deferred
        }

        private fun processCredit(
            key: NamespacedKey,
            credit: SlotCredit,
            debit: DebitCheck,
        ): Result =
            when (val marker = debit.saved.marker(key)) {
                SavedMarker.Missing -> startCredit(key, credit, debit)
                SavedMarker.Unavailable -> Result.Deferred
                is SavedMarker.Available -> resumeCredit(key, marker.bytes)
            }

        private fun resumeCredit(
            key: NamespacedKey,
            receipt: ByteArray,
        ): Result {
            val rollback = state.rollback as? Rollback.Restored
            if (rollback == null || rollback.player.get() !== player || !receipt.contentEquals(rollback.receipt)) {
                return Result.Deferred
            }

            // A save succeeded before confirmation failed. Persist the rollback before regranting.
            player.saveData()
            val updated = reads.readAndCollectFailure(refund.playerId)
            return if (updated.marker(key) == SavedMarker.Missing && !player.persistentDataContainer.has(key)) {
                state.rollback = null
                Result.Recheck
            } else {
                Result.Deferred
            }
        }

        private fun startCredit(
            key: NamespacedKey,
            credit: SlotCredit,
            debit: DebitCheck,
        ): Result {
            state.rollback = null
            return log.duringCredit { applyCredit(key, credit, debit) }
        }

        @Suppress("TooGenericExceptionCaught")
        private fun applyCredit(
            key: NamespacedKey,
            credit: SlotCredit,
            debit: DebitCheck,
        ): Result {
            val receipt = BedRefundReceiptCodec.encode(refund, credit.slot)
            val records = player.persistentDataContainer

            // The final read belongs to this transaction until we know the rollback outcome.
            val problem =
                try {
                    records.set(key, PersistentDataType.BYTE_ARRAY, receipt)
                    check(records.matches(key, receipt)) { "Bed credit receipt was not stored" }
                    player.inventory.setRefundSlot(credit.slot, credit.after)
                    check(player.inventory.refundSlot(credit.slot) == credit.after) { "Bed credit was not applied" }
                    player.saveData()
                    val snapshot = reads.readPrimary(refund.playerId)
                    val confirmed = debit.matches(snapshot) && snapshot.contains(key, receipt)
                    if (confirmed && records.matches(key, receipt)) {
                        return Result.Confirmed(receipt)
                    }

                    snapshot.failure
                } catch (failure: Throwable) {
                    failure
                }

            val recovery = compensate(records, key, credit, receipt)
            reportFailure(problem = problem, recovery = recovery)
            return Result.Deferred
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

        @Suppress("TooGenericExceptionCaught")
        private fun compensate(
            records: PersistentDataContainer,
            key: NamespacedKey,
            credit: SlotCredit,
            receipt: ByteArray,
        ): RuntimeException? {
            state.rollback = Rollback.Interrupted
            try {
                restore(records, key, credit, receipt)
            } catch (first: RuntimeException) {
                // A provider can throw before or after a mutation. Recheck ownership before one repair.
                try {
                    restore(records, key, credit, receipt)
                } catch (second: RuntimeException) {
                    val problem = IllegalStateException("Cannot restore bed credit", first)
                    if (second !== first) {
                        problem.addSuppressed(second)
                    }

                    return problem
                }

                val action = "complete the first rollback attempt for bed refund ${refund.id} (retry succeeded)"
                reads.recordFailure(refund.playerId, first, operation = action)
            }

            state.rollback = Rollback.Restored(WeakReference(player), receipt)
            return null
        }

        private fun restore(
            records: PersistentDataContainer,
            key: NamespacedKey,
            credit: SlotCredit,
            receipt: ByteArray,
        ) {
            val inventory = player.inventory
            val current = inventory.refundSlot(credit.slot)
            check(current == credit.before || current == credit.after) { "Bed credit slot changed during rollback" }

            // Never deliberately leave a live receipt after taking back its item.
            if (records.has(key)) {
                check(records.matches(key, receipt)) { "Bed credit receipt changed during rollback" }
                records.remove(key)
                check(!records.has(key)) { "Bed credit receipt removal failed" }
            }

            if (inventory.refundSlot(credit.slot) == credit.after) {
                inventory.setRefundSlot(credit.slot, credit.before)
            }

            check(inventory.refundSlot(credit.slot) == credit.before) { "Bed credit slot was not restored" }
        }
    }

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
            return SlotCredit(preferred, before = null, after = item.clone())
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
            SlotCredit(empty, before = null, after = item.clone())
        } else {
            null
        }
    }

    private fun PersistentDataContainer.matches(
        key: NamespacedKey,
        receipt: ByteArray,
    ): Boolean = get(key, PersistentDataType.BYTE_ARRAY)?.contentEquals(receipt) == true

    private fun PlayerInventory.refundSlot(slot: Int): ItemStack? {
        val item = if (slot == OFF_HAND) itemInOffHand else getItem(slot)
        return item?.takeUnless { it.isEmpty }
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

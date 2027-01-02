// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks.placement.items

import org.bukkit.GameMode
import org.bukkit.Material
import org.bukkit.World
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.block.BlockState
import org.bukkit.block.data.BlockData
import org.bukkit.entity.Player
import org.bukkit.event.block.Action
import org.bukkit.event.block.BlockMultiPlaceEvent
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.PlayerInventory
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import ru.h1karo.sharecontrol.core.blocks.BlockPosition
import ru.h1karo.sharecontrol.core.blocks.marks.BlockAttribution
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMark
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatchRejection
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatchSnapshot
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatches.BlockMarkBatchReadResult
import ru.h1karo.sharecontrol.core.context.WorldId
import ru.h1karo.sharecontrol.core.profiles.ProfileAccess
import ru.h1karo.sharecontrol.core.profiles.ProfileMode
import ru.h1karo.sharecontrol.core.profiles.ProfileState
import ru.h1karo.sharecontrol.paper.blocks.beds.refunds.PendingBedRefund
import ru.h1karo.sharecontrol.paper.blocks.beds.refunds.SaveBedRefund
import ru.h1karo.sharecontrol.paper.config.PluginSettings
import ru.h1karo.sharecontrol.paper.config.PluginSettingsSnapshot
import ru.h1karo.sharecontrol.paper.event.profiles.access.ProfileActionGuard
import ru.h1karo.sharecontrol.paper.event.profiles.access.ProfileInventoryUses
import ru.h1karo.sharecontrol.paper.testing.proxy
import java.lang.reflect.Proxy
import java.util.UUID
import java.util.logging.Level
import java.util.logging.LogRecord
import java.util.logging.Logger

internal class PlacementItemUsesTest {
    private val id = UUID.randomUUID()
    private var mode = GameMode.SURVIVAL
    private var held = Stack(1)
    private val offhand = Stack(1)
    private val inventory = createInventory()
    private val player =
        proxy(Player::class.java) { method ->
            when (method) {
                "getGameMode" -> mode
                "getUniqueId" -> id
                "getInventory" -> inventory
                else -> error(method)
            }
        }
    private val refunds = Refunds()
    private val inventoryUses = ProfileInventoryUses()
    private val actions =
        ProfileActionGuard(
            ProfileAccess { ProfileState.admitted(ProfileMode.SURVIVAL) },
            object : PluginSettings {
                override val current = PluginSettingsSnapshot.recovery()
            },
        )
    private val tracker = PlacementItemUses(refunds, actions, inventoryUses, Checks)

    @Test
    fun retriesTheSameRecordedDebitUntilAcceptedAndNeverQueuesItTwice() {
        val event = capture(held)
        val attempt = checkNotNull(tracker.findRefund(event))
        tracker.finishDispatch(event, Logger.getAnonymousLogger())
        assertNull(tracker.findRefund(event))
        assertTrue(tracker.settleRollback(attempt))
        assertTrue(refunds.requests.isEmpty())

        tracker.confirmBedDebit(player)
        tracker.confirmBedDebit(player)
        val debit = refunds.debits.single()
        assertEquals(id, debit.playerId)
        assertEquals(4, debit.mainHandSlot)
        assertEquals(ProfileMode.SURVIVAL, debit.mode)
        assertFalse(tracker.settleRollback(attempt))
        assertTrue(tracker.settleRollback(attempt))
        assertTrue(tracker.settleRollback(attempt))
        assertEquals(listOf(debit, debit), refunds.requests)
    }

    @Test
    fun equalReplacementAfterCaptureDoesNotAuthorizeAStagedDebit() {
        val event = capture(held)
        val attempt = checkNotNull(tracker.findRefund(event))
        held = held.clone()
        tracker.finishDispatch(event, Logger.getAnonymousLogger())
        tracker.confirmBedDebit(player)
        assertTrue(tracker.settleRollback(attempt))
        assertTrue(refunds.debits.isEmpty())
        assertTrue(refunds.requests.isEmpty())
    }

    @Test
    fun replacingTheContextAfterObservationCannotCreateADebitEvenWithTheExpectedCount() {
        held = Stack(2)
        val event = capture(Stack(1), afterObservation = { held = Stack(1) })
        assertEquals(1, held.amount)
        tracker.finishDispatch(event, Logger.getAnonymousLogger())
        tracker.confirmBedDebit(player)
        assertTrue(refunds.debits.isEmpty())
        assertTrue(refunds.requests.isEmpty())
    }

    @Test
    fun aModeChangeBeforeConsumptionCannotChargeTheEarlierProfile() {
        held = Stack(2)
        val event = capture(Stack(1), afterObservation = { mode = GameMode.CREATIVE })
        assertTrue(tracker.requiresVeto(event))
        assertEquals(2, held.amount)
        tracker.finishDispatch(event, Logger.getAnonymousLogger())
        tracker.confirmBedDebit(player)
        assertTrue(refunds.debits.isEmpty())
    }

    @Test
    fun aRealDebitSurvivesReplacementByAnEarlierPlacementListener() {
        held = Stack(2)
        val event = capture(Stack(1), beforeCapture = { held = Stack(7) })
        assertEquals(7, held.amount)
        val debit = refunds.debits.single()
        assertEquals(4, debit.mainHandSlot)
        assertEquals(ProfileMode.SURVIVAL, debit.mode)
        tracker.finishDispatch(event, Logger.getAnonymousLogger())
        tracker.confirmBedDebit(player)
        assertEquals(listOf(debit), refunds.debits)
    }

    @Test
    fun detachedOffhandKeepsItsOriginalOwnerWhenTheModeChanges() {
        held = Stack(3)
        val event = capture(Stack(1), EquipmentSlot.OFF_HAND)
        assertEquals(3, held.amount)
        assertEquals(0, offhand.amount)
        assertEquals(1, refunds.debits.size)
        val debit = refunds.debits.single()
        assertNull(debit.mainHandSlot)
        assertEquals(ProfileMode.SURVIVAL, debit.mode)
        assertFalse(tracker.requiresVeto(event))
        mode = GameMode.CREATIVE
        assertTrue(tracker.requiresVeto(event))
        mode = GameMode.SURVIVAL
        assertTrue(inventoryUses.recordSwitchConflictIfReserved(player))
        assertTrue(tracker.requiresVeto(event))
        tracker.finishDispatch(event, Logger.getAnonymousLogger())
        tracker.confirmBedDebit(player)
        assertEquals(listOf(debit), refunds.debits)
    }

    @Nested
    inner class VetoConfirmation {
        private val worldId = WorldId(UUID.randomUUID())
        private val foot = BlockPosition(worldId, 15, 64, 0)
        private val head = foot.copy(x = 16)
        private val mark = BlockMark("stone", BlockAttribution(id), UUID.randomUUID())
        private val original = snapshot(mark)
        private var current: BlockMarkBatchReadResult = BlockMarkBatchReadResult.Available(original)
        private var replacement: BlockPosition? = null
        private val reads = mutableListOf<String>()
        private val records = mutableListOf<LogRecord>()
        private val logger =
            object : Logger(null, null) {
                override fun log(record: LogRecord) {
                    records += record
                }
            }

        @Test
        fun finalApprovalSkipsRollbackReadsEvenAfterAnEarlierVeto() {
            dispatch(cancelled = true).isCancelled = false
            tracker.finishTick()
            assertTrue(reads.isEmpty())
            assertTrue(records.isEmpty())
            assertTrue(refunds.requests.isEmpty())
        }

        @Test
        fun lateVetoWithoutAnOriginalSnapshotCannotUseFreshMarksAsProof() {
            dispatch(expected = null).isCancelled = true
            tracker.finishTick()
            assertEquals(listOf("15", "16"), reads)
            assertUnconfirmed()
        }

        @Test
        fun aReplacedHeadStopsConfirmationBeforeReadingMarks() {
            dispatch().isCancelled = true
            replacement = head
            tracker.finishTick()
            assertEquals(listOf("15", "16"), reads)
            assertUnconfirmed()
        }

        @Test
        fun unreadableMarksLeaveOneRecoveryWarningWithoutRepeatingTheStorageFailure() {
            dispatch().isCancelled = true
            current = BlockMarkBatchReadResult.Rejected(BlockMarkBatchRejection.UNAVAILABLE)
            tracker.finishTick()
            tracker.finishTick()
            assertEquals(listOf("15", "16", "marks"), reads)
            assertUnconfirmed()
        }

        @Test
        fun changedAttributionOnTheSameRevisionWithholdsCredit() {
            dispatch().isCancelled = true
            val changed = mark.copy(attribution = BlockAttribution(UUID.randomUUID()))
            current = BlockMarkBatchReadResult.Available(snapshot(changed))
            tracker.finishTick()
            assertUnconfirmed()
        }

        @Test
        fun publicationRetryUsesTheConfirmedDebitWithoutCheckingANewerOccupant() {
            dispatch().setBuild(false)
            assertTrue(reads.isEmpty())
            tracker.finishTick()
            val debit = refunds.debits.single()
            assertEquals(listOf(debit), refunds.requests)
            assertEquals(Level.INFO, records.single().level)

            replacement = foot
            tracker.finishTick()
            tracker.finishTick()
            assertEquals(listOf(debit, debit), refunds.requests)
            assertEquals(listOf("15", "16", "marks"), reads)
            assertEquals(1, records.size)
        }

        private fun assertUnconfirmed() {
            assertTrue(refunds.requests.isEmpty())
            val record = records.single()
            assertEquals(Level.WARNING, record.level)
            assertNull(record.thrown)
            val reference = "Bed rollback ${refunds.debits.single().id} for $id at ${listOf(foot, head)}"
            assertTrue(record.message.contains(reference))
        }

        private fun snapshot(headMark: BlockMark) = BlockMarkBatchSnapshot(mapOf(foot to null, head to headMark), false)

        private fun dispatch(
            expected: BlockMarkBatchSnapshot? = original,
            cancelled: Boolean = false,
        ): BlockMultiPlaceEvent {
            val event = capture(Stack(1), states = listOf(state(foot), state(head)))
            val refund = checkNotNull(tracker.findRefund(event))
            refund.watchBedMarks(expected) {
                reads += "marks"
                current
            }
            event.isCancelled = cancelled
            tracker.finishDispatch(event, logger)
            return event
        }

        private fun state(position: BlockPosition): BlockState {
            val world = proxy(World::class.java) { if (it == "getUID") worldId.value else error(it) }
            val previous = proxy(BlockData::class.java)
            val data = proxy(BlockData::class.java) { if (it == "equals") replacement != position else error(it) }
            val block =
                proxy(Block::class.java) {
                    when (it) {
                        "getType" -> Material.WHITE_BED
                        "getWorld" -> world
                        "getX" -> position.x
                        "getY" -> position.y
                        "getZ" -> position.z
                        "getBlockData" -> data.also { reads += position.x.toString() }
                        else -> error(it)
                    }
                }
            return proxy(BlockState::class.java) {
                when (it) {
                    "getBlock" -> block
                    "getBlockData" -> previous
                    else -> error(it)
                }
            }
        }
    }

    private fun capture(
        receiver: Stack,
        hand: EquipmentSlot = EquipmentSlot.HAND,
        afterObservation: () -> Unit = {},
        beforeCapture: () -> Unit = {},
        states: List<BlockState>? = null,
    ): BlockMultiPlaceEvent {
        val previous = states ?: listOf(singleState())
        val block = previous.first().block
        val use = PlayerInteractEvent(player, Action.RIGHT_CLICK_BLOCK, receiver, block, BlockFace.UP, hand)
        tracker.beforePlacement(use)
        val context = if (hand == EquipmentSlot.OFF_HAND) offhand else held
        tracker.beforeConsumption(player)
        afterObservation()

        // Paper stages the receiver but shrinks a substituted context before creating the event.
        if (context !== receiver && mode != GameMode.CREATIVE) {
            context.amount--
        }

        val event = BlockMultiPlaceEvent(previous, block, inventory.getItem(hand), player, true, hand)
        beforeCapture()
        tracker.captureItem(event)
        return event
    }

    private fun createInventory(): PlayerInventory {
        val type = PlayerInventory::class.java
        return Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { _, method, args ->
            when (method.name) {
                "getHeldItemSlot" -> 4
                "getItemInMainHand" -> held
                "getItemInOffHand" -> offhand
                "getItem" -> findItem(args.single())
                else -> error(method.name)
            }
        } as PlayerInventory
    }

    private fun findItem(slot: Any): Stack? =
        when (slot) {
            EquipmentSlot.HAND, 4 -> held
            EquipmentSlot.OFF_HAND, 40 -> offhand
            else -> null
        }

    private fun singleState(): BlockState {
        val block = proxy(Block::class.java) { if (it == "getType") Material.WHITE_BED else error(it) }
        return proxy(BlockState::class.java) { if (it == "getBlock") block else error(it) }
    }

    private object Checks : PlacementItemChecks {
        override fun findDepletedItem(
            inventory: PlayerInventory,
            mainHandSlot: Int?,
            context: ItemStack,
        ): ItemStack? {
            val slot = if (mainHandSlot == null) inventory.itemInOffHand else inventory.getItem(mainHandSlot)
            return if (slot === context) context.asOne() else null
        }

        override fun isBlockItem(stack: ItemStack?): Boolean = stack is Stack

        override fun isSameNativeStack(
            first: ItemStack,
            second: ItemStack,
        ): Boolean = first === second
    }

    private class Stack(
        private var value: Int,
    ) : ItemStack() {
        override fun getType(): Material = Material.WHITE_BED

        override fun isEmpty(): Boolean = value == 0

        override fun getAmount(): Int = value

        override fun setAmount(amount: Int) {
            value = amount
        }

        override fun hasItemMeta(): Boolean = false

        override fun clone(): Stack = Stack(value)

        override fun asOne(): ItemStack = Stack(1)

        override fun serializeAsBytes(): ByteArray = byteArrayOf(value.toByte())

        override fun equals(other: Any?): Boolean = other is Stack && value == other.value

        override fun hashCode(): Int = value
    }

    private class Refunds : SaveBedRefund {
        val debits = mutableListOf<PendingBedRefund>()
        val requests = mutableListOf<PendingBedRefund>()

        override fun enqueue(refund: PendingBedRefund) {
            requests += refund
            if (requests.size == 1) {
                throw SaveBedRefund.Conflict()
            }
        }

        override fun record(
            player: Player,
            refund: PendingBedRefund,
        ) {
            debits += refund
        }

        override fun committed(refund: PendingBedRefund): Unit = error("Unexpected commit")
    }
}

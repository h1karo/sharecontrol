// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks.placement.items

import org.bukkit.GameMode
import org.bukkit.Material
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.block.BlockState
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
import org.junit.jupiter.api.Test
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
import java.util.UUID
import java.util.logging.Logger

internal class PlacementItemUsesTest {
    private val id = UUID.randomUUID()
    private var mode = GameMode.SURVIVAL
    private var held = Stack(1)
    private val inventory =
        proxy(PlayerInventory::class.java) { method ->
            when (method) {
                "getHeldItemSlot" -> 4
                "getItem", "getItemInOffHand" -> held
                else -> error(method)
            }
        }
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
        val event = capture(Stack(1), EquipmentSlot.OFF_HAND)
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

    private fun capture(
        receiver: Stack,
        hand: EquipmentSlot = EquipmentSlot.HAND,
        afterObservation: () -> Unit = {},
        beforeCapture: () -> Unit = {},
    ): BlockMultiPlaceEvent {
        val block = proxy(Block::class.java) { if (it == "getType") Material.WHITE_BED else error(it) }
        val state = proxy(BlockState::class.java) { if (it == "getBlock") block else error(it) }
        val use = PlayerInteractEvent(player, Action.RIGHT_CLICK_BLOCK, receiver, block, BlockFace.UP, hand)
        tracker.beforePlacement(use)
        val context = held
        tracker.beforeConsumption(player)
        afterObservation()

        // Paper stages the receiver but shrinks a substituted context before creating the event.
        if (context !== receiver && mode != GameMode.CREATIVE) {
            context.amount--
        }

        val event = BlockMultiPlaceEvent(listOf(state), block, held, player, true, hand)
        beforeCapture()
        tracker.captureItem(event)
        return event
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

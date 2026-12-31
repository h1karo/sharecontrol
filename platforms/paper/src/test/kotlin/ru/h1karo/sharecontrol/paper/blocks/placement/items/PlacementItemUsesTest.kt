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
import ru.h1karo.sharecontrol.paper.blocks.testing.blockProxy
import ru.h1karo.sharecontrol.paper.config.PluginSettings
import ru.h1karo.sharecontrol.paper.config.PluginSettingsSnapshot
import ru.h1karo.sharecontrol.paper.event.profiles.access.ProfileActionGuard
import ru.h1karo.sharecontrol.paper.event.profiles.access.ProfileInventoryUses
import java.util.UUID
import java.util.logging.Logger

internal class PlacementItemUsesTest {
    private val id = UUID.randomUUID()
    private var mode = GameMode.SURVIVAL
    private var held = Stack(1)
    private val inventory =
        blockProxy(PlayerInventory::class.java) { method ->
            when (method) {
                "getHeldItemSlot" -> 4
                "getItem", "getItemInOffHand" -> held
                else -> error(method)
            }
        }
    private val player =
        blockProxy(Player::class.java) { method ->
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
            ProfileAccess { ProfileState(ProfileMode.SURVIVAL, usableProfile = true, pendingOrQuarantined = false) },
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
    ): BlockMultiPlaceEvent {
        val block = blockProxy(Block::class.java) { if (it == "getType") Material.WHITE_BED else error(it) }
        val state = blockProxy(BlockState::class.java) { if (it == "getBlock") block else error(it) }
        val use = PlayerInteractEvent(player, Action.RIGHT_CLICK_BLOCK, receiver, block, BlockFace.UP, hand)
        tracker.beforePlacement(use)
        tracker.beforeConsumption(player)
        val event = BlockMultiPlaceEvent(listOf(state), block, receiver, player, true, hand)
        tracker.captureItem(event)
        return event
    }

    private object Checks : PlacementItemChecks {
        override fun isBlockItem(stack: ItemStack?): Boolean = stack is Stack

        override fun isSameNativeStack(
            first: ItemStack,
            second: ItemStack,
        ): Boolean = first === second
    }

    private class Stack(
        private val value: Int,
    ) : ItemStack() {
        override fun getType(): Material = Material.WHITE_BED

        override fun isEmpty(): Boolean = false

        override fun hasItemMeta(): Boolean = false

        override fun clone(): Stack = Stack(value)

        override fun asOne(): ItemStack = clone()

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

// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks.placement.items

import org.bukkit.GameMode
import org.bukkit.block.Block
import org.bukkit.entity.Player
import org.bukkit.event.block.BlockMultiPlaceEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.ItemStack
import ru.h1karo.sharecontrol.core.profiles.ProfileMode

/** Paper calls useOn on the receiver, but UseOnContext takes the slot after interaction. */
@Suppress("LongParameterList")
internal class BedInteraction private constructor(
    val mode: GameMode,
    val hand: EquipmentSlot,
    val receiver: ItemStack,
    val support: Block?,
    val mainHandSlot: Int?,
    private val context: ItemStack,
    val detached: Boolean,
    val beforeUse: ItemStack,
    initialDebit: ItemStack?,
    profile: ProfileMode?,
    private val checks: PlacementItemChecks,
) {
    var debitMode = mode
        private set
    private var debitItem = initialDebit
    var debitProfile = profile
        private set

    fun beforeConsumption(
        player: Player,
        profile: ProfileMode?,
    ) {
        debitMode = player.gameMode
        debitProfile = profile
        if (!detached) {
            debitItem = context.clone()
            return
        }

        // A detached context needs a live slot both here and at the consumption boundary.
        val inventory = player.inventory
        val slot = if (mainHandSlot == null) inventory.itemInOffHand else inventory.getItem(mainHandSlot)
        val present = slot != null && !context.isEmpty && checks.isSameNativeStack(context, slot)
        debitItem = if (present) context else null
    }

    fun findDebitItem(event: BlockMultiPlaceEvent): ItemStack? {
        if (!detached) {
            return debitItem
        }

        // Paper 273 consumes one from this context after BLOCK_PLACE, before constructing the
        // event. The last callback can edit both count and components, so use the remaining item.
        return when {
            debitProfile == null || debitMode != event.player.gameMode || debitItem == null -> null
            context.isEmpty -> checks.findDepletedItem(event.player.inventory, mainHandSlot, context)
            ownsContext(event) -> context.asOne()
            else -> null
        }
    }

    private fun ownsContext(event: BlockMultiPlaceEvent): Boolean {
        // The event retains the slot mirror even if an earlier placement listener replaces it.
        if (checks.isSameNativeStack(context, event.itemInHand)) {
            return true
        }

        // A hotbar switch can make the event show another slot entirely.
        val original = mainHandSlot?.let { event.player.inventory.getItem(it) }
        return original != null && checks.isSameNativeStack(context, original)
    }

    companion object {
        @Suppress("LongParameterList")
        fun capture(
            mode: GameMode,
            hand: EquipmentSlot,
            player: Player,
            receiver: ItemStack,
            support: Block?,
            profile: ProfileMode?,
            checks: PlacementItemChecks,
        ): BedInteraction {
            val slot = player.inventory.heldItemSlot.takeIf { hand == EquipmentSlot.HAND }
            val context = player.inventory.getItem(hand)
            val detached = !checks.isSameNativeStack(receiver, context)
            return BedInteraction(
                mode,
                hand,
                receiver = receiver,
                support = support,
                mainHandSlot = slot,
                context = context,
                detached = detached,
                beforeUse = receiver.clone(),
                initialDebit = if (detached) null else context.clone(),
                profile = profile,
                checks = checks,
            )
        }
    }
}

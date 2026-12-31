// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks.placement.items

import org.bukkit.GameMode
import org.bukkit.block.Block
import org.bukkit.entity.Player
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
    initialDebit: ItemStack,
    profile: ProfileMode?,
    private val checks: PlacementItemChecks,
) {
    var debitMode = mode
        private set
    var debitItem = initialDebit
        private set
    var debitProfile = profile
        private set

    fun beforeConsumption(
        player: Player,
        profile: ProfileMode?,
    ) {
        debitMode = player.gameMode
        debitProfile = profile
        val inventory = player.inventory
        val slot = if (mainHandSlot == null) inventory.itemInOffHand else inventory.getItem(mainHandSlot)
        // A second replacement can detach the context itself before Paper consumes from it.
        val lostContext = detached && (slot == null || !checks.isSameNativeStack(context, slot))
        debitItem = if (lostContext) ItemStack.empty() else context.clone()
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
                initialDebit = context.clone(),
                profile = profile,
                checks = checks,
            )
        }
    }
}

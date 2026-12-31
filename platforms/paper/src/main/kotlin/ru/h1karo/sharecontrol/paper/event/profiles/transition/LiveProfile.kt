// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.profiles.transition

import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import ru.h1karo.sharecontrol.core.profiles.inventory.EffectSnapshot
import ru.h1karo.sharecontrol.core.profiles.inventory.InventorySnapshot
import ru.h1karo.sharecontrol.core.profiles.inventory.ItemData
import ru.h1karo.sharecontrol.paper.event.profiles.temporary.hasTemporaryProfileSlots

internal class LiveProfile(
    private val player: Player,
) {
    val size: Int
        get() = player.inventory.size

    fun capture(): InventorySnapshot =
        InventorySnapshot(
            slots = player.inventory.contents.map { item -> item.present()?.let { ItemData(it.serializeAsBytes()) } },
            selectedSlot = player.inventory.heldItemSlot,
            level = player.level,
            progress = player.exp,
            totalExperience = player.totalExperience,
        )

    fun effects(): List<EffectSnapshot> =
        player.activePotionEffects.map { effect ->
            EffectSnapshot(
                key = effect.type.key.toString(),
                duration = effect.duration,
                amplifier = effect.amplifier,
                ambient = effect.isAmbient,
                particles = effect.hasParticles(),
                icon = effect.hasIcon(),
            )
        }

    fun hasEffects(): Boolean = player.activePotionEffects.isNotEmpty()

    fun hasTemporaryItems(): Boolean {
        val view = player.openInventory
        if (view.cursor.present() != null) {
            return true
        }

        val top = view.topInventory
        return top.hasTemporaryProfileSlots() && top.contents.any { it.present() != null }
    }

    /** Deserialize the entire snapshot before any slot changes. */
    fun decode(snapshot: InventorySnapshot): Array<ItemStack?> {
        require(snapshot.slots.size == size) { "Profile size does not match the player inventory" }
        return snapshot.slots
            .map { item ->
                item?.let {
                    val decoded = ItemStack.deserializeBytes(it.bytes())
                    require(!decoded.isEmpty) { "Occupied profile slot decoded to an empty item" }
                    decoded
                }
            }.toTypedArray()
    }

    fun matches(
        snapshot: InventorySnapshot,
        items: Array<ItemStack?>,
    ): Boolean {
        if (!matchesExperience(snapshot) || player.inventory.heldItemSlot != snapshot.selectedSlot) {
            return false
        }

        return player.inventory.contents.map { it.present() } == items.asList()
    }

    private fun matchesExperience(snapshot: InventorySnapshot): Boolean {
        val sameLevel = player.level == snapshot.level && player.exp == snapshot.progress
        return sameLevel && player.totalExperience == snapshot.totalExperience
    }

    fun apply(
        snapshot: InventorySnapshot,
        items: Array<ItemStack?>,
    ) {
        player.inventory.contents = items
        player.inventory.heldItemSlot = snapshot.selectedSlot
        player.level = snapshot.level
        player.exp = snapshot.progress
        player.totalExperience = snapshot.totalExperience
    }

    fun clearEffects() {
        for (effect in player.activePotionEffects) {
            player.removePotionEffect(effect.type)
        }
    }

    private fun ItemStack?.present(): ItemStack? = this?.takeUnless { it.isEmpty }
}

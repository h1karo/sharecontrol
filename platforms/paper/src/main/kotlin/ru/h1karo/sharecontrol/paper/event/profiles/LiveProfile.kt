// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.profiles

import org.bukkit.GameMode
import org.bukkit.entity.Player
import org.bukkit.event.inventory.InventoryType
import org.bukkit.inventory.ItemStack
import ru.h1karo.sharecontrol.core.profiles.EffectSnapshot
import ru.h1karo.sharecontrol.core.profiles.InventorySnapshot
import ru.h1karo.sharecontrol.core.profiles.ItemData
import ru.h1karo.sharecontrol.core.profiles.ProfileMode

internal fun GameMode.profileMode(): ProfileMode =
    when (this) {
        GameMode.SURVIVAL -> ProfileMode.SURVIVAL
        GameMode.CREATIVE -> ProfileMode.CREATIVE
        GameMode.ADVENTURE -> ProfileMode.ADVENTURE
        GameMode.SPECTATOR -> ProfileMode.SPECTATOR
    }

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
        return top.contents.any { it.present() != null } && top.type in temporaryInterfaces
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
        val experienceMatches =
            player.level == snapshot.level &&
                player.exp == snapshot.progress &&
                player.totalExperience == snapshot.totalExperience
        if (!experienceMatches || player.inventory.heldItemSlot != snapshot.selectedSlot) {
            return false
        }

        return player.inventory.contents.map { it.present() } == items.asList()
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

    private companion object {
        val temporaryInterfaces: Set<InventoryType> by lazy {
            setOf(
                InventoryType.CRAFTING,
                InventoryType.WORKBENCH,
                InventoryType.ENCHANTING,
                InventoryType.MERCHANT,
                InventoryType.ANVIL,
                InventoryType.SMITHING,
                InventoryType.BEACON,
                InventoryType.LOOM,
                InventoryType.CARTOGRAPHY,
                InventoryType.GRINDSTONE,
                InventoryType.STONECUTTER,
            )
        }
    }
}

// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.profiles.access

import com.destroystokyo.paper.event.player.PlayerPickupExperienceEvent
import com.destroystokyo.paper.event.player.PlayerRecipeBookClickEvent
import com.google.inject.Inject
import io.papermc.paper.event.entity.EntityLoadCrossbowEvent
import io.papermc.paper.event.player.PlayerPickItemEvent
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.enchantment.EnchantItemEvent
import org.bukkit.event.entity.EntityPickupItemEvent
import org.bukkit.event.inventory.InventoryClickEvent
import org.bukkit.event.inventory.InventoryDragEvent
import org.bukkit.event.inventory.InventoryOpenEvent
import org.bukkit.event.inventory.TradeSelectEvent
import org.bukkit.event.player.PlayerDropItemEvent
import org.bukkit.event.player.PlayerEditBookEvent
import org.bukkit.event.player.PlayerItemConsumeEvent
import org.bukkit.event.player.PlayerItemDamageEvent
import org.bukkit.event.player.PlayerItemHeldEvent
import org.bukkit.event.player.PlayerPickupArrowEvent
import org.bukkit.event.player.PlayerSwapHandItemsEvent
import org.bukkit.event.player.PlayerTakeLecternBookEvent

// Paper registers distinct item events separately even when they share the same veto.

@Suppress("TooManyFunctions")
internal class ProfileItemGuard
    @Inject
    constructor(
        private val actions: ProfileActionGuard,
    ) : Listener {
        // InventoryCreativeEvent and CraftItemEvent use the InventoryClickEvent handlers.
        @EventHandler(priority = EventPriority.MONITOR)
        fun onClick(event: InventoryClickEvent) {
            actions.veto(event.whoClicked as? Player, event)
        }

        @EventHandler(priority = EventPriority.MONITOR)
        fun onDrag(event: InventoryDragEvent) {
            actions.veto(event.whoClicked as? Player, event)
        }

        @EventHandler(priority = EventPriority.MONITOR)
        fun onOpen(event: InventoryOpenEvent) {
            actions.veto(event.player as? Player, event)
        }

        @EventHandler(priority = EventPriority.MONITOR)
        fun onTradeSelect(event: TradeSelectEvent) {
            actions.veto(event.whoClicked as? Player, event)
        }

        @EventHandler(priority = EventPriority.MONITOR)
        fun onEnchant(event: EnchantItemEvent) {
            actions.veto(event.enchanter, event)
        }

        @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
        fun onEditBook(event: PlayerEditBookEvent) {
            actions.veto(event.player, event)
        }

        @EventHandler(priority = EventPriority.MONITOR)
        fun finishEditBook(event: PlayerEditBookEvent) {
            actions.veto(event.player, event)
        }

        @EventHandler(priority = EventPriority.MONITOR)
        fun onRecipe(event: PlayerRecipeBookClickEvent) {
            actions.veto(event.player, event)
        }

        @EventHandler(priority = EventPriority.MONITOR)
        fun onTakeLecternBook(event: PlayerTakeLecternBookEvent) {
            actions.veto(event.player, event)
        }

        @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
        fun onDrop(event: PlayerDropItemEvent) {
            actions.veto(event.player, event)
        }

        @EventHandler(priority = EventPriority.MONITOR)
        fun finishDrop(event: PlayerDropItemEvent) {
            actions.veto(event.player, event)
        }

        @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
        fun onPickup(event: EntityPickupItemEvent) {
            actions.veto(event.entity as? Player, event)
        }

        @EventHandler(priority = EventPriority.MONITOR)
        fun finishPickup(event: EntityPickupItemEvent) {
            actions.veto(event.entity as? Player, event)
        }

        // Paper shares this handler list for block and entity picking.
        @EventHandler(priority = EventPriority.MONITOR)
        fun onPickItem(event: PlayerPickItemEvent) {
            actions.veto(event.player, event)
        }

        @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
        fun onArrowPickup(event: PlayerPickupArrowEvent) {
            actions.veto(event.player, event)
        }

        @EventHandler(priority = EventPriority.MONITOR)
        fun finishArrowPickup(event: PlayerPickupArrowEvent) {
            actions.veto(event.player, event)
        }

        @EventHandler(priority = EventPriority.MONITOR)
        fun onExperiencePickup(event: PlayerPickupExperienceEvent) {
            actions.veto(event.player, event)
        }

        @EventHandler(priority = EventPriority.MONITOR)
        fun onLoadCrossbow(event: EntityLoadCrossbowEvent) {
            actions.veto(event.entity as? Player, event)
        }

        @EventHandler(priority = EventPriority.MONITOR)
        fun onConsume(event: PlayerItemConsumeEvent) {
            actions.veto(event.player, event)
        }

        @EventHandler(priority = EventPriority.MONITOR)
        fun onItemDamage(event: PlayerItemDamageEvent) {
            actions.veto(event.player, event)
        }

        @EventHandler(priority = EventPriority.MONITOR)
        fun onHeldSlot(event: PlayerItemHeldEvent) {
            actions.veto(event.player, event)
        }

        @EventHandler(priority = EventPriority.MONITOR)
        fun onSwapHands(event: PlayerSwapHandItemsEvent) {
            actions.veto(event.player, event)
        }
    }

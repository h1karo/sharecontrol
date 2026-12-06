// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.profiles

import com.destroystokyo.paper.event.player.PlayerPickupExperienceEvent
import com.destroystokyo.paper.event.player.PlayerRecipeBookClickEvent
import com.google.inject.Inject
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.entity.EntityPickupItemEvent
import org.bukkit.event.inventory.InventoryClickEvent
import org.bukkit.event.inventory.InventoryDragEvent
import org.bukkit.event.inventory.InventoryOpenEvent
import org.bukkit.event.player.PlayerDropItemEvent
import org.bukkit.event.player.PlayerEditBookEvent
import org.bukkit.event.player.PlayerItemConsumeEvent
import org.bukkit.event.player.PlayerItemDamageEvent
import org.bukkit.event.player.PlayerItemHeldEvent
import org.bukkit.event.player.PlayerPickupArrowEvent
import org.bukkit.event.player.PlayerSwapHandItemsEvent

// Paper registers distinct item events separately even when they share the same veto.

@Suppress("TooManyFunctions")
internal class ProfileItemGuard
    @Inject
    constructor(
        private val actions: ProfileActionGuard,
    ) : Listener {
        // InventoryCreativeEvent and CraftItemEvent use the InventoryClickEvent handlers.
        @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
        fun onClick(event: InventoryClickEvent) {
            actions.veto(event.whoClicked as? Player, event)
        }

        @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
        fun onDrag(event: InventoryDragEvent) {
            actions.veto(event.whoClicked as? Player, event)
        }

        @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
        fun onOpen(event: InventoryOpenEvent) {
            actions.veto(event.player as? Player, event)
        }

        @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
        fun onEditBook(event: PlayerEditBookEvent) {
            actions.veto(event.player, event)
        }

        @EventHandler(priority = EventPriority.MONITOR)
        fun finishEditBook(event: PlayerEditBookEvent) {
            actions.veto(event.player, event)
        }

        @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
        fun onRecipe(event: PlayerRecipeBookClickEvent) {
            actions.veto(event.player, event)
        }

        @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
        fun onDrop(event: PlayerDropItemEvent) {
            actions.veto(event.player, event)
        }

        @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
        fun onPickup(event: EntityPickupItemEvent) {
            actions.veto(event.entity as? Player, event)
        }

        @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
        fun onArrowPickup(event: PlayerPickupArrowEvent) {
            actions.veto(event.player, event)
        }

        @EventHandler(priority = EventPriority.MONITOR)
        fun finishArrowPickup(event: PlayerPickupArrowEvent) {
            actions.veto(event.player, event)
        }

        @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
        fun onExperiencePickup(event: PlayerPickupExperienceEvent) {
            actions.veto(event.player, event)
        }

        @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
        fun onConsume(event: PlayerItemConsumeEvent) {
            actions.veto(event.player, event)
        }

        @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
        fun onItemDamage(event: PlayerItemDamageEvent) {
            actions.veto(event.player, event)
        }

        @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
        fun onHeldSlot(event: PlayerItemHeldEvent) {
            actions.veto(event.player, event)
        }

        @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
        fun onSwapHands(event: PlayerSwapHandItemsEvent) {
            actions.veto(event.player, event)
        }
    }

// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.profiles.temporary

import com.destroystokyo.paper.event.player.PlayerPostRespawnEvent
import io.papermc.paper.event.player.PlayerInventorySlotChangeEvent
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.inventory.InventoryCloseEvent
import org.bukkit.event.inventory.InventoryType
import org.bukkit.event.player.PlayerChangedWorldEvent
import org.bukkit.event.player.PlayerJoinEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.event.server.PluginDisableEvent
import org.bukkit.inventory.CraftingInventory
import org.bukkit.inventory.InventoryView
import org.bukkit.plugin.Plugin
import ru.h1karo.sharecontrol.core.profiles.ProfileAccess
import ru.h1karo.sharecontrol.paper.event.profiles.access.ProfileActionGuard

internal class TemporaryItemListener(
    private val profiles: ProfileAccess,
    private val actions: ProfileActionGuard,
    private val plugin: Plugin,
    private val items: ProfileTemporaryItems,
    private val recovery: TemporaryItemRecovery,
) : Listener {
    @EventHandler(priority = EventPriority.MONITOR)
    fun onClose(event: InventoryCloseEvent) {
        val player = event.player as? Player ?: return
        retainBlocked(player, event.view, scheduleRecovery = true)
    }

    private fun retainBlocked(
        player: Player,
        view: InventoryView,
        scheduleRecovery: Boolean = false,
    ) {
        if (items.isRetaining(view) || actions.blocks(player)) {
            retainOwned(player, view, scheduleRecovery)
        }
    }

    private fun retainOwned(
        player: Player,
        view: InventoryView,
        scheduleRecovery: Boolean = false,
    ) {
        val state = profiles.state(player.uniqueId)
        items.close(player, state.playableMode, view, scheduleRecovery)
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun onJoin(event: PlayerJoinEvent) {
        recovery.schedule(event.player)
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    fun onQuit(event: PlayerQuitEvent) {
        val player = event.player
        recovery.forget(player)

        val view = player.openInventory
        // Paper can return the default menu's cursor after quit without firing a close event.
        if (view.isDefaultCraftingMenu()) {
            retainOwned(player, view)
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun onRespawn(event: PlayerPostRespawnEvent) {
        recovery.schedule(event.player)
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun onWorldChange(event: PlayerChangedWorldEvent) {
        recovery.schedule(event.player)
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun onPluginDisable(event: PluginDisableEvent) {
        if (event.plugin !== plugin) {
            return
        }

        recovery.detach()
        if (plugin.server.isStopping) {
            // Paper returns open menu inputs after disabling the plugins.
            for (player in plugin.server.onlinePlayers) {
                val view = player.openInventory
                if (view.isDefaultCraftingMenu()) {
                    retainOwned(player, view)
                } else {
                    retainBlocked(player, view)
                }
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun onSlotChange(event: PlayerInventorySlotChangeEvent) {
        recovery.schedule(event.player)
    }
}

private fun InventoryView.isDefaultCraftingMenu(): Boolean =
    topInventory is CraftingInventory && topInventory.type == InventoryType.CRAFTING

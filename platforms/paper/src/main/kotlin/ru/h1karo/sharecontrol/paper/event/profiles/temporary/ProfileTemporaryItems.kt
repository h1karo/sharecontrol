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
import org.bukkit.inventory.ItemStack
import org.bukkit.plugin.Plugin
import ru.h1karo.sharecontrol.core.profiles.ProfileAccess
import ru.h1karo.sharecontrol.core.profiles.ProfileMode
import ru.h1karo.sharecontrol.paper.event.profiles.access.ProfileActionGuard
import ru.h1karo.sharecontrol.paper.storage.profiles.PlayerStorageDiagnostics
import ru.h1karo.sharecontrol.paper.storage.profiles.TemporaryItemStore
import java.util.IdentityHashMap

@Suppress("TooManyFunctions")
internal class ProfileTemporaryItems(
    private val profiles: ProfileAccess,
    private val actions: ProfileActionGuard,
    private val plugin: Plugin,
    private val store: TemporaryItemStore,
) : Listener {
    private val scheduled = IdentityHashMap<Player, Any>()
    private val retaining = IdentityHashMap<InventoryView, TemporaryProfileInventory>()
    private val diagnostics = PlayerStorageDiagnostics { plugin.logger }

    class SettlementFailure(
        cause: RuntimeException? = null,
    ) : RuntimeException("Temporary profile inputs could not be settled", cause)

    /**
     * Queue the captured inputs or archive them for manual recovery when no owner is available.
     * A nested close only drains the remaining slots. The outer operation owns persistence and rollback.
     * @throws SettlementFailure if the outer operation fails after capture.
     */
    fun retain(
        player: Player,
        owner: ProfileMode?,
        view: InventoryView = player.openInventory,
    ) {
        val active = retaining[view]
        if (active != null) {
            active.clearRemaining()
            return
        }

        val temporary = TemporaryProfileInventory.capture(view)
        if (temporary.items.isNotEmpty()) {
            retainNew(player, owner, view, temporary)
        }
    }

    /**
     * Consume personal inputs only on a confirmed Creative death without inventory retention.
     * @throws SettlementFailure if a retention owns the view or clearing fails after capture.
     */
    fun discard(player: Player) {
        val view = player.openInventory
        if (view in retaining) {
            throw SettlementFailure()
        }

        val temporary = TemporaryProfileInventory.capture(view)
        if (temporary.items.isNotEmpty()) {
            retainNew(player, ProfileMode.CREATIVE, view, temporary, discard = true)
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private fun retainNew(
        player: Player,
        owner: ProfileMode?,
        view: InventoryView,
        temporary: TemporaryProfileInventory,
        discard: Boolean = false,
    ) {
        retaining[view] = temporary
        try {
            val inputs = store.capture(temporary.items)
            // Clearing the view can synchronously close it. Append after any nested retention.
            temporary.clearAnd(
                canRestore = { player.openInventory === view },
                preserve = { removed -> store.archive(player, owner, removed) },
            ) {
                if (discard) {
                    // A newly populated slot would otherwise survive death via the close queue.
                    check(!temporary.hasLiveInputs()) { "A temporary input was added during Creative death" }
                    return@clearAnd
                }

                store.append(player, owner, temporary.items, inputs)
            }
        } catch (failure: RuntimeException) {
            reportRecoveryFailure(player, failure)
            throw SettlementFailure(failure)
        } finally {
            retaining.remove(view)
        }
    }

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
        if (view !in retaining && !actions.blocks(player)) {
            return
        }

        retainOwned(player, view, scheduleRecovery)
    }

    private fun retainOwned(
        player: Player,
        view: InventoryView,
        scheduleRecovery: Boolean = false,
    ) {
        val state = profiles.state(player.uniqueId)
        try {
            retain(player, state.activeMode.takeIf { state.usableProfile }, view)
        } catch (_: SettlementFailure) {
            // Close and quit cannot be cancelled. Failed retention must not start a restore.
            return
        }

        if (scheduleRecovery) {
            schedule(player)
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun onJoin(event: PlayerJoinEvent) {
        schedule(event.player)
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    fun onQuit(event: PlayerQuitEvent) {
        val player = event.player
        scheduled.remove(player)

        val view = player.openInventory
        // Paper can return the default menu's cursor after quit without firing a close event.
        if (view.isDefaultCraftingMenu()) {
            retainOwned(player, view)
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun onRespawn(event: PlayerPostRespawnEvent) {
        schedule(event.player)
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun onWorldChange(event: PlayerChangedWorldEvent) {
        schedule(event.player)
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun onPluginDisable(event: PluginDisableEvent) {
        if (event.plugin !== plugin) {
            return
        }

        cancelScheduledRecovery()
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

    fun cancelScheduledRecovery() {
        scheduled.clear()
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun onSlotChange(event: PlayerInventorySlotChangeEvent) {
        schedule(event.player)
    }

    @Suppress("TooGenericExceptionCaught")
    fun schedule(player: Player) {
        if (!plugin.isEnabled || !player.isOnline) {
            return
        }

        val hasQueue = store.hasQueue(player)
        if (!hasQueue || player in scheduled) {
            return
        }

        val token = Any()
        scheduled[player] = token
        try {
            plugin.server.scheduler.runTask(plugin, Runnable { restoreScheduled(player, token) })
        } catch (failure: RuntimeException) {
            scheduled.remove(player, token)
            diagnostics.report("schedule temporary profile recovery", player.uniqueId, failure)
        }
    }

    private fun restoreScheduled(
        player: Player,
        token: Any,
    ) {
        val current = scheduled.remove(player, token)
        if (!current || !plugin.isEnabled) {
            return
        }

        if (plugin.server.getPlayer(player.uniqueId) === player && !player.isDead) {
            restore(player)
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private fun restore(player: Player) {
        if (actions.blocks(player)) {
            return
        }

        val state = profiles.state(player.uniqueId)
        val owner = state.activeMode?.takeIf { state.usableProfile } ?: return
        try {
            val items = store.readQueue(player, owner)
            if (items.isNotEmpty()) {
                restoreInventory(player, owner, items)
            }
        } catch (failure: RuntimeException) {
            reportRecoveryFailure(player, failure)
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private fun restoreInventory(
        player: Player,
        owner: ProfileMode,
        items: List<ItemStack>,
    ) {
        val inventory = player.inventory
        val before = inventory.storageContents.map { it?.clone() }.toTypedArray()
        try {
            val remaining = items.mapNotNull { item -> inventory.addItem(item.clone())[0] }
            if (remaining != items) {
                store.replaceQueue(player, owner, remaining)
            }
        } catch (failure: RuntimeException) {
            try {
                inventory.storageContents = before
            } catch (rollback: RuntimeException) {
                // Providers may reuse the write exception on a later attempt.
                throw IllegalStateException("Temporary inventory rollback failed", failure).apply {
                    addSuppressed(rollback)
                }
            }

            throw failure
        }
    }

    private fun reportRecoveryFailure(
        player: Player,
        failure: RuntimeException,
    ) {
        diagnostics.report("preserve temporary profile items", player.uniqueId, failure)
    }
}

private fun InventoryView.isDefaultCraftingMenu(): Boolean =
    topInventory is CraftingInventory && topInventory.type == InventoryType.CRAFTING

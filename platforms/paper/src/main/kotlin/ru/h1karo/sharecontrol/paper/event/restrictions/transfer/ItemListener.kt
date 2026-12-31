// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.restrictions.transfer

import com.google.inject.Inject
import org.bukkit.GameMode
import org.bukkit.entity.Player
import org.bukkit.event.Cancellable
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.entity.EntityPickupItemEvent
import org.bukkit.event.entity.PlayerDeathEvent
import org.bukkit.event.inventory.InventoryCloseEvent
import org.bukkit.event.player.PlayerAttemptPickupItemEvent
import org.bukkit.event.player.PlayerDropItemEvent
import org.bukkit.event.player.PlayerPickupArrowEvent
import org.bukkit.event.server.PluginDisableEvent
import org.bukkit.inventory.InventoryView
import org.bukkit.plugin.java.JavaPlugin
import ru.h1karo.sharecontrol.core.profiles.ProfileMode
import ru.h1karo.sharecontrol.core.restrictions.transfer.Transfer
import ru.h1karo.sharecontrol.core.restrictions.transfer.Transfer.Endpoint
import ru.h1karo.sharecontrol.core.restrictions.transfer.Transfer.Operation
import ru.h1karo.sharecontrol.core.restrictions.transfer.TransferRequest.Decision
import ru.h1karo.sharecontrol.paper.event.profiles.temporary.ProfileTemporaryItems
import ru.h1karo.sharecontrol.paper.event.profiles.temporary.TemporaryProfileInventory

internal class ItemListener
    @Inject
    constructor(
        private val access: TransferAccess,
        private val temporary: ProfileTemporaryItems,
        private val plugin: JavaPlugin,
    ) : Listener {
        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        fun onDrop(event: PlayerDropItemEvent) {
            val drop = Transfer(source = Endpoint.PERSONAL, destination = Endpoint.GROUND, operation = Operation.DROP)
            if (access.decideAndReportFailure(event.player, drop) != Decision.ALLOW) {
                event.isCancelled = true
            }
        }

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        fun onAttempt(event: PlayerAttemptPickupItemEvent) {
            pickup(event.player, event)
        }

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        fun onPickup(event: EntityPickupItemEvent) {
            pickup(event.entity as? Player ?: return, event)
        }

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        fun onArrow(event: PlayerPickupArrowEvent) {
            pickup(event.player, event)
        }

        private fun pickup(
            player: Player,
            event: Cancellable,
        ) {
            val pickup =
                Transfer(source = Endpoint.GROUND, destination = Endpoint.PERSONAL, operation = Operation.PICKUP)
            if (access.decideAndReportFailure(player, pickup) != Decision.ALLOW) {
                event.isCancelled = true
            }
        }

        @EventHandler(priority = EventPriority.MONITOR)
        fun onClose(event: InventoryCloseEvent) {
            val player = event.player as? Player ?: return
            handleOverflow(player, event.view, schedule = true)
        }

        @EventHandler(priority = EventPriority.MONITOR)
        fun onDisable(event: PluginDisableEvent) {
            if (event.plugin === plugin && plugin.server.isStopping) {
                for (player in plugin.server.onlinePlayers) {
                    handleOverflow(player, player.openInventory, schedule = false)
                }
            }
        }

        private fun handleOverflow(
            player: Player,
            view: InventoryView,
            schedule: Boolean,
        ) {
            val personal =
                Transfer(source = Endpoint.PERSONAL, destination = Endpoint.PERSONAL, operation = Operation.CLICK)
            if (player.gameMode != GameMode.CREATIVE) {
                return
            }

            if (access.decideAndReportFailure(player, personal) != Decision.ALLOW) {
                return
            }

            // Count each stack independently. If a merge is necessary, let the profile queue do it safely.
            val inventory = player.inventory
            val inputs = TemporaryProfileInventory.capture(view)
            val slots =
                inputs.items.sumOf { item ->
                    val limit = minOf(inventory.maxStackSize, item.maxStackSize)
                    1 + (item.amount - 1) / limit
                }
            val space = inventory.storageContents.count { it == null || it.isEmpty }
            if (slots > space) {
                handleClosingInputs(player, view, inputs, personal, schedule)
            }
        }

        private fun handleClosingInputs(
            player: Player,
            view: InventoryView,
            inputs: TemporaryProfileInventory,
            personal: Transfer,
            schedule: Boolean,
        ) {
            var retained = false

            fun settleBatch() {
                try {
                    temporary.retain(player, ProfileMode.CREATIVE, view)
                    retained = true
                } catch (_: ProfileTemporaryItems.SettlementFailure) {
                    // Close cannot be cancelled. A prior successful batch still needs its restore.
                }
            }

            settleBatch()
            // Retry once from live slots after a crafting callback, excluding already archived inputs.
            if (player.openInventory === view && inputs.hasLiveInputs() && player.gameMode == GameMode.CREATIVE) {
                val decision = access.decideAndReportFailure(player, personal)
                if (decision == Decision.ALLOW && player.openInventory === view) {
                    settleBatch()
                }
            }

            if (retained && schedule) {
                temporary.schedule(player)
            }
        }

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        fun onDeath(event: PlayerDeathEvent) {
            // ProfileDeathListener owns preservation and recovery while the profile is blocked.
            val death = Transfer(source = Endpoint.PERSONAL, destination = Endpoint.GROUND, operation = Operation.DEATH)
            if (access.decideAndReportFailure(event.entity, death) == Decision.SUPPRESS_REWARDS) {
                event.drops.clear()
                event.setShouldDropExperience(false)
                event.droppedExp = 0

                try {
                    settleInputs(event)
                } catch (_: ProfileTemporaryItems.SettlementFailure) {
                    event.isCancelled = true
                }
            }
        }

        // Paper can close the menu after dispatch and drop the cursor separately from the death drops.
        private fun settleInputs(event: PlayerDeathEvent) {
            if (event.keepInventory) {
                temporary.retain(event.entity, ProfileMode.CREATIVE)
            } else {
                temporary.discard(event.entity)
            }
        }
    }

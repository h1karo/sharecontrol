// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.restrictions.production

import com.google.inject.Inject
import io.papermc.paper.event.block.BlockPreDispenseEvent
import io.papermc.paper.event.entity.ItemTransportingEntitySortEvent
import io.papermc.paper.event.entity.ItemTransportingEntityValidateTargetEvent
import io.papermc.paper.event.inventory.PrepareHopperTransferEvent
import org.bukkit.event.Event
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.block.CrafterCraftEvent
import org.bukkit.event.inventory.InventoryMoveItemEvent
import org.bukkit.event.inventory.InventoryPickupItemEvent
import ru.h1karo.sharecontrol.core.restrictions.interaction.MachineProduction.ALLOW

internal class MachineActions
    @Inject
    constructor(
        private val origins: ProductionOrigins,
    ) : Listener {
        @EventHandler(priority = EventPriority.MONITOR)
        fun validate(event: ItemTransportingEntityValidateTargetEvent) {
            if (event.isAllowed && origins.readTargetAndReportFailure(event.block) != ALLOW) {
                event.isAllowed = false
            }
        }

        @EventHandler(priority = EventPriority.MONITOR)
        fun sort(event: ItemTransportingEntitySortEvent) {
            if (event.result == Event.Result.DENY) {
                return
            }

            if (origins.readContainerAndReportFailure(event.containerInventory) != ALLOW) {
                event.result = Event.Result.DENY
            }
        }

        @EventHandler(priority = EventPriority.MONITOR)
        fun prepare(event: PrepareHopperTransferEvent) {
            val source = origins.readAndReportFailure(event.source)
            if (source != ALLOW || origins.readAndReportFailure(event.destination) != ALLOW) {
                for (slot in 0 until event.source.size) {
                    event.setSlotAllowed(slot, false)
                }
            }
        }

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        fun move(event: InventoryMoveItemEvent) {
            val source = origins.readAndReportFailure(event.source)
            if (source != ALLOW || origins.readAndReportFailure(event.destination) != ALLOW) {
                event.isCancelled = true
            }
        }

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        fun pickup(event: InventoryPickupItemEvent) {
            if (origins.readAndReportFailure(event.inventory) != ALLOW) {
                event.isCancelled = true
            }
        }

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        fun dispense(event: BlockPreDispenseEvent) {
            if (origins.readOutputAndReportFailure(event.block) != ALLOW) {
                event.isCancelled = true
            }
        }

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        fun craft(event: CrafterCraftEvent) {
            // Cancelling the later move alone can lose the recipe inputs.
            if (origins.readOutputAndReportFailure(event.block) != ALLOW) {
                event.isCancelled = true
            }
        }
    }

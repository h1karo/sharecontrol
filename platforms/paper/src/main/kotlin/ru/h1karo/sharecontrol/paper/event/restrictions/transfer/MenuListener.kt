// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.restrictions.transfer

import com.destroystokyo.paper.event.player.PlayerRecipeBookClickEvent
import com.destroystokyo.paper.event.server.ServerTickStartEvent
import com.google.inject.Inject
import io.papermc.paper.event.player.PlayerChangeBeaconEffectEvent
import io.papermc.paper.event.player.PlayerPurchaseEvent
import org.bukkit.entity.Player
import org.bukkit.event.Cancellable
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.inventory.InventoryClickEvent
import org.bukkit.event.inventory.InventoryCloseEvent
import org.bukkit.event.inventory.InventoryDragEvent
import org.bukkit.event.inventory.InventoryOpenEvent
import org.bukkit.event.inventory.InventoryType
import org.bukkit.event.inventory.TradeSelectEvent
import org.bukkit.event.player.PlayerChangedWorldEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.event.player.PlayerTakeLecternBookEvent
import org.bukkit.inventory.InventoryView
import org.bukkit.inventory.MerchantInventory
import org.bukkit.plugin.java.JavaPlugin
import ru.h1karo.sharecontrol.core.restrictions.transfer.Transfer
import ru.h1karo.sharecontrol.core.restrictions.transfer.Transfer.Endpoint
import ru.h1karo.sharecontrol.core.restrictions.transfer.Transfer.Operation
import ru.h1karo.sharecontrol.core.restrictions.transfer.TransferRequest.Decision
import ru.h1karo.sharecontrol.messages.Message
import ru.h1karo.sharecontrol.messages.MessageService
import ru.h1karo.sharecontrol.paper.delivery.deliverMessage
import ru.h1karo.sharecontrol.paper.delivery.messageLocale

// Paper dispatches menu buttons independently of clicks and drags.
@Suppress("TooManyFunctions")
internal class MenuListener
    @Inject
    constructor(
        private val plugin: JavaPlugin,
        private val access: TransferAccess,
        private val menus: ActiveMenus,
        private val messages: MessageService,
    ) : Listener {
        private val transferDenied = Message("transfers", "denied", emptyMap(), Message.Cause.STANDALONE_NOTICE)

        @EventHandler(priority = EventPriority.LOWEST)
        fun beginOpen(event: InventoryOpenEvent) {
            menus.beginOpen(event, event.player.world)
        }

        @EventHandler(priority = EventPriority.MONITOR)
        fun onOpen(event: InventoryOpenEvent) {
            val original = menus.finishOpen(event)
            val player = event.player as? Player ?: return
            val view = event.view
            val transfer =
                Transfer(source = Endpoint.PERSONAL, destination = view.endpoint(), operation = Operation.OPEN)
            if (event.isCancelled) {
                return
            }

            val stale = original !== player.world
            if (stale || access.decideAndReportFailure(player, transfer, view.otherPlayer()) != Decision.ALLOW) {
                event.isCancelled = true
                deliverMessage(messages.resolve(transferDenied, player.messageLocale()), player, plugin.logger)
            } else {
                menus.opened(player, view)
                if (view.type == InventoryType.CRAFTER) {
                    menus.trackCrafter(view)
                }
            }
        }

        @EventHandler(priority = EventPriority.MONITOR)
        fun onClose(event: InventoryCloseEvent) = menus.closed(event.view)

        @EventHandler(priority = EventPriority.MONITOR)
        fun onQuit(event: PlayerQuitEvent) = menus.quit(event.player)

        @EventHandler(priority = EventPriority.LOWEST)
        @Suppress("UNUSED_PARAMETER")
        fun onTickStart(event: ServerTickStartEvent) = menus.closeDeniedCrafters()

        @EventHandler(priority = EventPriority.MONITOR)
        fun onClick(event: InventoryClickEvent) {
            applyMenuPolicy(event.view, event, event.transfer())
        }

        @EventHandler(priority = EventPriority.MONITOR)
        fun onDrag(event: InventoryDragEvent) {
            val target = event.view.endpoint()
            val transfer = Transfer(source = Endpoint.PERSONAL, destination = target, operation = Operation.DRAG)
            applyMenuPolicy(event.view, event, transfer)
        }

        @EventHandler(priority = EventPriority.MONITOR)
        fun onSelect(event: TradeSelectEvent) {
            val transfer =
                Transfer(source = Endpoint.PERSONAL, destination = Endpoint.MERCHANT, operation = Operation.CLICK)
            applyMenuPolicy(event.view, event, transfer)
        }

        // These events omit the view. Capture the source before other listeners can replace the menu.
        @EventHandler(priority = EventPriority.LOWEST)
        fun beginRecipe(event: PlayerRecipeBookClickEvent) {
            val player = event.player
            menus.beginRecipe(event, player)
        }

        @EventHandler(priority = EventPriority.MONITOR)
        fun onRecipe(event: PlayerRecipeBookClickEvent) {
            val source = menus.finishRecipe(event)
            val player = event.player
            if (source == null || source.mode != player.gameMode || source.world !== player.world) {
                event.isCancelled = true
                return
            }

            val transfer =
                Transfer(source = Endpoint.PERSONAL, destination = source.view.endpoint(), operation = Operation.CLICK)
            applyMenuPolicy(source.view, event, transfer)
        }

        @EventHandler(priority = EventPriority.LOWEST)
        fun beginPurchase(event: PlayerPurchaseEvent) {
            val view = event.player.openInventory
            if ((view.topInventory as? MerchantInventory)?.merchant == event.merchant) {
                menus.beginButton(event, view)
            }
        }

        @EventHandler(priority = EventPriority.LOWEST)
        fun beginBeacon(event: PlayerChangeBeaconEffectEvent) {
            val view = event.player.openInventory
            if (view.type == InventoryType.BEACON && view.topInventory.location?.block == event.beacon) {
                menus.beginButton(event, view)
            }
        }

        @EventHandler(priority = EventPriority.LOWEST)
        fun beginTakeBook(event: PlayerTakeLecternBookEvent) {
            val view = event.player.openInventory
            val source = event.lectern?.block ?: return
            if (view.type == InventoryType.LECTERN && view.topInventory.location?.block == source) {
                menus.beginButton(event, view)
            }
        }

        private fun finishButton(
            event: Cancellable,
            transfer: Transfer,
        ) {
            val view = menus.finishButton(event)
            if (view == null) {
                event.isCancelled = true
            } else {
                applyMenuPolicy(view, event, transfer)
            }
        }

        @EventHandler(priority = EventPriority.MONITOR)
        fun onPurchase(event: PlayerPurchaseEvent) {
            val transfer =
                Transfer(source = Endpoint.MERCHANT, destination = Endpoint.PERSONAL, operation = Operation.CLICK)
            finishButton(event, transfer)
        }

        @EventHandler(priority = EventPriority.MONITOR)
        fun onBeacon(event: PlayerChangeBeaconEffectEvent) {
            val transfer =
                Transfer(source = Endpoint.PERSONAL, destination = Endpoint.CONTAINER, operation = Operation.CLICK)
            finishButton(event, transfer)
        }

        @EventHandler(priority = EventPriority.MONITOR)
        fun onTakeBook(event: PlayerTakeLecternBookEvent) {
            val transfer =
                Transfer(source = Endpoint.CONTAINER, destination = Endpoint.PERSONAL, operation = Operation.CLICK)
            finishButton(event, transfer)
        }

        @EventHandler(priority = EventPriority.MONITOR)
        fun onWorldChange(event: PlayerChangedWorldEvent) {
            val player = event.player
            val view = player.openInventory
            if (view.endpoint() != Endpoint.PERSONAL) {
                menus.onSharedWorldChange(player, view)
            }
        }

        private fun applyMenuPolicy(
            view: InventoryView,
            event: Cancellable,
            transfer: Transfer,
        ) {
            val player = view.player as? Player ?: return
            val stale = menus.isStale(view, player)
            val denied = stale || access.decideAndReportFailure(player, transfer, view.otherPlayer()) != Decision.ALLOW
            if (denied || player.openInventory !== view || menus.isClosing(view)) {
                event.isCancelled = true
                if (view.endpoint() != Endpoint.PERSONAL && player.openInventory === view) {
                    menus.closeLater(player, view)
                }
            }
        }
    }

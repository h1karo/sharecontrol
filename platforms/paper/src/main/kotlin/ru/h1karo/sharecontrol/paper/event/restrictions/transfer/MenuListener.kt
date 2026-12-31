// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.restrictions.transfer

import com.destroystokyo.paper.event.player.PlayerRecipeBookClickEvent
import com.destroystokyo.paper.event.server.ServerTickStartEvent
import com.google.inject.Inject
import io.papermc.paper.event.player.PlayerChangeBeaconEffectEvent
import io.papermc.paper.event.player.PlayerPurchaseEvent
import org.bukkit.GameMode
import org.bukkit.World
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
import org.bukkit.scheduler.BukkitTask
import ru.h1karo.sharecontrol.core.restrictions.transfer.Transfer
import ru.h1karo.sharecontrol.core.restrictions.transfer.Transfer.Endpoint
import ru.h1karo.sharecontrol.core.restrictions.transfer.Transfer.Operation
import ru.h1karo.sharecontrol.core.restrictions.transfer.TransferRequest.Decision
import ru.h1karo.sharecontrol.messages.MessageService
import ru.h1karo.sharecontrol.paper.delivery.deliverMessage
import ru.h1karo.sharecontrol.paper.delivery.messageLocale
import java.util.IdentityHashMap
import java.util.UUID
import java.util.WeakHashMap

// Paper dispatches menu buttons independently of clicks and drags.
@Suppress("TooManyFunctions")
internal class MenuListener
    @Inject
    constructor(
        private val plugin: JavaPlugin,
        private val access: TransferAccess,
        private val messages: MessageService,
    ) : Listener {
        private val opening = IdentityHashMap<InventoryOpenEvent, World>()
        private val openedIn = WeakHashMap<InventoryView, UUID>()
        private val buttons = IdentityHashMap<Cancellable, InventoryView>()
        private val recipes = IdentityHashMap<PlayerRecipeBookClickEvent, RecipeSource>()
        private val crafters = mutableSetOf<InventoryView>()
        private val closing = IdentityHashMap<InventoryView, BukkitTask>()

        @EventHandler(priority = EventPriority.LOWEST)
        fun beginOpen(event: InventoryOpenEvent) {
            opening[event] = event.player.world
        }

        @EventHandler(priority = EventPriority.MONITOR)
        fun onOpen(event: InventoryOpenEvent) {
            val original = opening.remove(event)
            val player = event.player as? Player ?: return
            val view = event.view
            val transfer = Transfer(Endpoint.PERSONAL, view.endpoint(), Operation.OPEN)
            if (event.isCancelled) {
                return
            }

            val stale = original !== player.world
            if (stale || access.decide(player, transfer, view.otherPlayer()) != Decision.ALLOW) {
                event.isCancelled = true
                deliverMessage(messages.resolve(transferDenied, player.messageLocale()), player, plugin.logger)
            } else {
                openedIn[view] = player.world.uid
                closing.remove(view)?.cancel()
                if (view.type == InventoryType.CRAFTER) {
                    crafters += view
                }
            }
        }

        @EventHandler(priority = EventPriority.MONITOR)
        fun onClose(event: InventoryCloseEvent) {
            recipes.values.removeIf { it.view === event.view }
            buttons.values.removeIf { it === event.view }
            crafters.remove(event.view)
            closing.remove(event.view)?.cancel()
        }

        @EventHandler(priority = EventPriority.MONITOR)
        fun onQuit(event: PlayerQuitEvent) {
            crafters.removeIf { it.player === event.player }
        }

        // Paper has no event for toggling an empty crafter slot. Limit stale access between transactions.
        @EventHandler(priority = EventPriority.LOWEST)
        @Suppress("UNUSED_PARAMETER")
        fun onTickStart(event: ServerTickStartEvent) {
            for (view in crafters.toList()) {
                val player = view.player as? Player
                if (player == null || !player.isOnline || player.openInventory !== view) {
                    crafters.remove(view)
                } else {
                    recheckCrafter(player, view)
                }
            }
        }

        private fun recheckCrafter(
            player: Player,
            view: InventoryView,
        ) {
            val request = Transfer(Endpoint.PERSONAL, Endpoint.CONTAINER, Operation.OPEN)
            val stale = openedIn[view] != player.world.uid || view in closing
            if (stale || access.decide(player, request) != Decision.ALLOW) {
                crafters.remove(view)
                if (player.openInventory === view) {
                    player.closeInventory()
                }
            }
        }

        @EventHandler(priority = EventPriority.MONITOR)
        fun onClick(event: InventoryClickEvent) {
            checkMenu(event.view, event, event.transfer())
        }

        @EventHandler(priority = EventPriority.MONITOR)
        fun onDrag(event: InventoryDragEvent) {
            val target = event.view.endpoint()
            checkMenu(event.view, event, Transfer(Endpoint.PERSONAL, target, Operation.DRAG))
        }

        @EventHandler(priority = EventPriority.MONITOR)
        fun onSelect(event: TradeSelectEvent) {
            checkMenu(event.view, event, Transfer(Endpoint.PERSONAL, Endpoint.MERCHANT, Operation.CLICK))
        }

        // These events omit the view. Capture the source before other listeners can replace the menu.
        @EventHandler(priority = EventPriority.LOWEST)
        fun beginRecipe(event: PlayerRecipeBookClickEvent) {
            val player = event.player
            recipes[event] = RecipeSource(player.openInventory, player.gameMode, player.world)
        }

        @EventHandler(priority = EventPriority.MONITOR)
        fun onRecipe(event: PlayerRecipeBookClickEvent) {
            val source = recipes.remove(event)
            val player = event.player
            if (source == null || source.mode != player.gameMode || source.world !== player.world) {
                event.isCancelled = true
                return
            }

            val transfer = Transfer(Endpoint.PERSONAL, source.view.endpoint(), Operation.CLICK)
            checkMenu(source.view, event, transfer)
        }

        @EventHandler(priority = EventPriority.LOWEST)
        fun beginPurchase(event: PlayerPurchaseEvent) {
            val view = event.player.openInventory
            if ((view.topInventory as? MerchantInventory)?.merchant == event.merchant) {
                buttons[event] = view
            }
        }

        @EventHandler(priority = EventPriority.LOWEST)
        fun beginBeacon(event: PlayerChangeBeaconEffectEvent) {
            val view = event.player.openInventory
            if (view.type == InventoryType.BEACON && view.topInventory.location?.block == event.beacon) {
                buttons[event] = view
            }
        }

        @EventHandler(priority = EventPriority.LOWEST)
        fun beginTakeBook(event: PlayerTakeLecternBookEvent) {
            val view = event.player.openInventory
            val source = event.lectern?.block ?: return
            if (view.type == InventoryType.LECTERN && view.topInventory.location?.block == source) {
                buttons[event] = view
            }
        }

        private fun finishButton(
            event: Cancellable,
            transfer: Transfer,
        ) {
            val view = buttons.remove(event)
            if (view == null) {
                event.isCancelled = true
            } else {
                checkMenu(view, event, transfer)
            }
        }

        @EventHandler(priority = EventPriority.MONITOR)
        fun onPurchase(event: PlayerPurchaseEvent) {
            val transfer = Transfer(Endpoint.MERCHANT, Endpoint.PERSONAL, Operation.CLICK)
            finishButton(event, transfer)
        }

        @EventHandler(priority = EventPriority.MONITOR)
        fun onBeacon(event: PlayerChangeBeaconEffectEvent) {
            val transfer = Transfer(Endpoint.PERSONAL, Endpoint.CONTAINER, Operation.CLICK)
            finishButton(event, transfer)
        }

        @EventHandler(priority = EventPriority.MONITOR)
        fun onTakeBook(event: PlayerTakeLecternBookEvent) {
            val transfer = Transfer(Endpoint.CONTAINER, Endpoint.PERSONAL, Operation.CLICK)
            finishButton(event, transfer)
        }

        @EventHandler(priority = EventPriority.MONITOR)
        fun onWorldChange(event: PlayerChangedWorldEvent) {
            val player = event.player
            val view = player.openInventory
            // Another world-change listener may already have opened a replacement at the destination.
            if (view.endpoint() != Endpoint.PERSONAL && openedIn[view] != player.world.uid) {
                closeLater(player, view)
            }
        }

        private fun checkMenu(
            view: InventoryView,
            event: Cancellable,
            transfer: Transfer,
        ) {
            val player = view.player as? Player ?: return
            val stale = openedIn[view]?.let { it != player.world.uid } == true
            val denied = stale || access.decide(player, transfer, view.otherPlayer()) != Decision.ALLOW
            if (denied || player.openInventory !== view || view in closing) {
                event.isCancelled = true
                if (view.endpoint() != Endpoint.PERSONAL && player.openInventory === view) {
                    closeLater(player, view)
                }
            }
        }

        private fun closeLater(
            player: Player,
            view: InventoryView,
        ) {
            if (view !in closing) {
                closing[view] =
                    plugin.server.scheduler.runTask(
                        plugin,
                        Runnable {
                            closing.remove(view)
                            if (player.isOnline && player.openInventory === view) {
                                player.closeInventory()
                            }
                        },
                    )
            }
        }

        fun clear() {
            opening.clear()
            buttons.clear()
            recipes.clear()
            crafters.clear()
            openedIn.clear()
            closing.values.forEach(BukkitTask::cancel)
            closing.clear()
        }

        private class RecipeSource(
            val view: InventoryView,
            val mode: GameMode,
            val world: World,
        )
    }

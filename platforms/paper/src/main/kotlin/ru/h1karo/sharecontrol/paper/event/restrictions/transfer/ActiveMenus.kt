// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.restrictions.transfer

import com.destroystokyo.paper.event.player.PlayerRecipeBookClickEvent
import org.bukkit.GameMode
import org.bukkit.World
import org.bukkit.entity.Player
import org.bukkit.event.Cancellable
import org.bukkit.event.inventory.InventoryOpenEvent
import org.bukkit.inventory.InventoryView
import org.bukkit.scheduler.BukkitTask
import ru.h1karo.sharecontrol.core.restrictions.transfer.Transfer
import ru.h1karo.sharecontrol.core.restrictions.transfer.Transfer.Operation
import ru.h1karo.sharecontrol.core.restrictions.transfer.Transfer.Scope
import ru.h1karo.sharecontrol.core.restrictions.transfer.TransferRequest.Decision
import java.util.IdentityHashMap
import java.util.UUID
import java.util.WeakHashMap

/** Tracks Paper dispatch identities and owns all view tasks until close, quit or listener detachment. */
@Suppress("TooManyFunctions")
internal class ActiveMenus(
    private val access: TransferAccess,
    private val schedule: (Runnable) -> BukkitTask,
) {
    private val opening = IdentityHashMap<InventoryOpenEvent, World>()
    private val openedIn = WeakHashMap<InventoryView, UUID>()
    private val buttons = IdentityHashMap<Cancellable, InventoryView>()
    private val recipes = IdentityHashMap<PlayerRecipeBookClickEvent, RecipeSource>()
    private val crafters = mutableSetOf<InventoryView>()
    private val closing = IdentityHashMap<InventoryView, PendingClose>()

    fun beginOpen(
        event: InventoryOpenEvent,
        world: World,
    ) {
        opening[event] = world
    }

    fun finishOpen(event: InventoryOpenEvent): World? = opening.remove(event)

    fun beginRecipe(
        event: PlayerRecipeBookClickEvent,
        player: Player,
    ) {
        recipes[event] = RecipeSource(player.openInventory, player.gameMode, player.world)
    }

    fun finishRecipe(event: PlayerRecipeBookClickEvent): RecipeSource? = recipes.remove(event)

    fun beginButton(
        event: Cancellable,
        view: InventoryView,
    ) {
        buttons[event] = view
    }

    fun finishButton(event: Cancellable): InventoryView? = buttons.remove(event)

    fun opened(
        player: Player,
        view: InventoryView,
    ) {
        openedIn[view] = player.world.uid
        closing.remove(view)?.task?.cancel()
    }

    fun trackCrafter(view: InventoryView) {
        crafters += view
    }

    /** Invalidate pending input, retaining weak world evidence for late events on the old view. */
    fun closed(view: InventoryView) {
        recipes.values.removeIf { it.view === view }
        buttons.values.removeIf { it === view }
        crafters.remove(view)
        closing.remove(view)?.task?.cancel()
    }

    fun quit(player: Player) {
        crafters.removeIf { it.player === player }

        for (view in closing.keys.toList()) {
            val request = closing[view] ?: continue
            if (request.player === player) {
                closing.remove(view)
                request.task.cancel()
            }
        }
    }

    // Paper has no event for toggling an empty crafter slot.
    fun closeDeniedCrafters() {
        for (view in crafters.toList()) {
            val player = view.player as? Player
            if (player == null || !player.isOnline || player.openInventory !== view) {
                crafters.remove(view)
            } else {
                closeCrafterIfDenied(player, view)
            }
        }
    }

    private fun closeCrafterIfDenied(
        player: Player,
        view: InventoryView,
    ) {
        val request = Transfer(Scope.CONTAINER, Operation.OPEN)
        val stale = !confirmedOpening(view, player) || view in closing
        if (stale || access.decideAndReportFailure(player, request) != Decision.ALLOW) {
            crafters.remove(view)
            if (player.openInventory === view) {
                player.closeInventory()
            }
        }
    }

    fun onSharedWorldChange(
        player: Player,
        view: InventoryView,
    ) {
        // Another world-change listener may already have opened a replacement at the destination.
        if (!confirmedOpening(view, player)) {
            closeLater(player, view)
        }
    }

    private fun confirmedOpening(
        view: InventoryView,
        player: Player,
    ): Boolean = openedIn[view] == player.world.uid

    fun openedInAnotherWorld(
        view: InventoryView,
        player: Player,
    ): Boolean = openedIn[view]?.let { it != player.world.uid } == true

    fun isClosing(view: InventoryView): Boolean = view in closing

    fun closeLater(
        player: Player,
        view: InventoryView,
    ) {
        if (view in closing) {
            return
        }

        val pending = PendingClose(player)
        val callback =
            Runnable {
                if (closing[view] !== pending) {
                    return@Runnable
                }

                closing.remove(view)
                if (player.isOnline && player.openInventory === view) {
                    player.closeInventory()
                }
            }
        pending.task = schedule(callback)
        closing[view] = pending
    }

    /** Cancel every remaining task when the transfer listeners detach. */
    fun clear() {
        opening.clear()
        buttons.clear()
        recipes.clear()
        crafters.clear()
        openedIn.clear()
        closing.values.forEach { it.task.cancel() }
        closing.clear()
    }

    private class PendingClose(
        val player: Player,
    ) {
        lateinit var task: BukkitTask
    }

    class RecipeSource(
        val view: InventoryView,
        val mode: GameMode,
        val world: World,
    )
}

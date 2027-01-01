// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.profiles.temporary

import org.bukkit.entity.Player
import org.bukkit.inventory.InventoryView
import org.bukkit.plugin.Plugin
import ru.h1karo.sharecontrol.core.profiles.ProfileMode
import ru.h1karo.sharecontrol.paper.diagnostics.PlayerStorageDiagnostics
import ru.h1karo.sharecontrol.paper.storage.profiles.TemporaryItemStore
import ru.h1karo.sharecontrol.paper.storage.profiles.TemporaryItemStore.Destination
import java.util.IdentityHashMap

/** Owns each live view until its inputs are committed or conditionally restored. */
internal class ProfileTemporaryItems(
    plugin: Plugin,
    private val store: TemporaryItemStore,
    private val recovery: TemporaryItemRecovery,
) {
    private val retaining = IdentityHashMap<InventoryView, TemporaryProfileInventory>()
    private val diagnostics = PlayerStorageDiagnostics { plugin.logger }

    class SettlementFailure(
        cause: RuntimeException? = null,
    ) : RuntimeException("Temporary profile inputs could not be settled", cause)

    fun isRetaining(view: InventoryView): Boolean = view in retaining

    /** A nested close can drain slots but cannot commit, retry or schedule the outer batch. */
    fun close(
        player: Player,
        owner: ProfileMode?,
        view: InventoryView,
        scheduleRecovery: Boolean,
    ) {
        val destination = settleClosingBatch(player, owner, view)
        if (scheduleRecovery && destination == Destination.QUEUE) {
            recovery.schedule(player)
        }
    }

    fun closeCreativeOverflow(
        player: Player,
        view: InventoryView,
        scheduleRecovery: Boolean,
        authorizeRetry: () -> Boolean,
    ) {
        if (isRetaining(view)) {
            settleClosingBatch(player, ProfileMode.CREATIVE, view)
            return
        }

        val inventory = player.inventory
        val inputs = TemporaryProfileInventory.capture(view)
        if (!inputs.overflows(inventory)) {
            return
        }

        val first = settleClosingBatch(player, ProfileMode.CREATIVE, view)
        var second: Destination? = null
        if (player.openInventory === view && inputs.hasLiveInputs()) {
            val authorized = authorizeRetry()
            if (authorized && player.openInventory === view) {
                second = settleClosingBatch(player, ProfileMode.CREATIVE, view)
            }
        }

        val queued = first == Destination.QUEUE || second == Destination.QUEUE
        if (queued && scheduleRecovery) {
            recovery.schedule(player)
        }
    }

    private fun settleClosingBatch(
        player: Player,
        owner: ProfileMode?,
        view: InventoryView,
    ): Destination? =
        try {
            retain(player, owner, view)
        } catch (_: SettlementFailure) {
            // Close cannot be cancelled. A prior committed batch still needs its restore.
            null
        }

    /**
     * Returns the committed destination, or null for empty inputs or a nested drain.
     * @throws SettlementFailure if the outer operation fails after capture.
     */
    fun retain(
        player: Player,
        owner: ProfileMode?,
        view: InventoryView = player.openInventory,
    ): Destination? {
        val active = retaining[view]
        if (active != null) {
            active.clearRemaining()
            return null
        }

        return settle(player, owner, view, discard = false)
    }

    /** @throws SettlementFailure if a retention owns the view or clearing fails after capture. */
    fun discard(player: Player) {
        val view = player.openInventory
        if (isRetaining(view)) {
            throw SettlementFailure()
        }

        settle(player, ProfileMode.CREATIVE, view, discard = true)
    }

    @Suppress("TooGenericExceptionCaught")
    private fun settle(
        player: Player,
        owner: ProfileMode?,
        view: InventoryView,
        discard: Boolean,
    ): Destination? {
        val temporary = TemporaryProfileInventory.capture(view)
        if (temporary.items.isEmpty()) {
            return null
        }

        retaining[view] = temporary
        try {
            val inputs = store.capture(temporary.items)
            // Clearing can synchronously close a different view and append to the same queue.
            return temporary.clearAnd(
                canRestore = { player.openInventory === view },
                preserve = { removed -> store.archive(player, owner, removed) },
            ) {
                if (discard) {
                    check(!temporary.hasLiveInputs()) { "A temporary input was added during Creative death" }
                    null
                } else {
                    store.append(player, owner, temporary.items, inputs)
                }
            }
        } catch (failure: RuntimeException) {
            diagnostics.report("preserve temporary profile items", player.uniqueId, failure)
            throw SettlementFailure(failure)
        } finally {
            retaining.remove(view)
        }
    }
}

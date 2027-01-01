// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.profiles.temporary

import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.bukkit.plugin.Plugin
import ru.h1karo.sharecontrol.core.profiles.ProfileAccess
import ru.h1karo.sharecontrol.core.profiles.ProfileMode
import ru.h1karo.sharecontrol.paper.diagnostics.PlayerStorageDiagnostics
import ru.h1karo.sharecontrol.paper.event.profiles.access.ProfileActionGuard
import ru.h1karo.sharecontrol.paper.storage.profiles.TemporaryItemStore
import java.util.IdentityHashMap

/** One pending delivery per live player on the server thread. Detach retires even tasks already dispatched. */
internal class TemporaryItemRecovery(
    private val profiles: ProfileAccess,
    private val actions: ProfileActionGuard,
    private val plugin: Plugin,
    private val store: TemporaryItemStore,
) {
    private val scheduled = IdentityHashMap<Player, Any>()
    private val diagnostics = PlayerStorageDiagnostics { plugin.logger }
    private var attached = false

    fun attach() {
        attached = true
    }

    fun detach() {
        attached = false
        scheduled.clear()
    }

    fun forget(player: Player) {
        scheduled.remove(player)
    }

    @Suppress("TooGenericExceptionCaught")
    fun schedule(player: Player) {
        if (!attached || !plugin.isEnabled || !player.isOnline) {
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
        val owner = state.playableMode ?: return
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

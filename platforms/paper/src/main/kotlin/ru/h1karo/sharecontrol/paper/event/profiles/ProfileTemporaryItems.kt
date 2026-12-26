// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.profiles

import com.destroystokyo.paper.event.player.PlayerPostRespawnEvent
import com.google.inject.Inject
import com.google.inject.Singleton
import io.papermc.paper.event.player.PlayerInventorySlotChangeEvent
import org.bukkit.NamespacedKey
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.inventory.InventoryCloseEvent
import org.bukkit.event.player.PlayerChangedWorldEvent
import org.bukkit.event.player.PlayerGameModeChangeEvent
import org.bukkit.event.player.PlayerJoinEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.inventory.CraftingInventory
import org.bukkit.inventory.InventoryView
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import org.bukkit.plugin.java.JavaPlugin
import ru.h1karo.sharecontrol.core.profiles.ProfileAccess
import ru.h1karo.sharecontrol.core.profiles.ProfileMode
import ru.h1karo.sharecontrol.paper.storage.profiles.PlayerProfileCodec
import java.util.UUID
import java.util.logging.Level

@Singleton
@Suppress("TooManyFunctions")
internal class ProfileTemporaryItems
    @Inject
    constructor(
        private val profiles: ProfileAccess,
        private val actions: ProfileActionGuard,
        private val plugin: JavaPlugin,
    ) : Listener {
        private val scheduled = mutableSetOf<Player>()
        private val retaining = mutableSetOf<Player>()
        private val profileKeys = ProfileMode.entries.associateWith { mode -> recoveryKey(mode.name.lowercase()) }
        private val unassignedKey = recoveryKey("unassigned")

        fun retain(
            player: Player,
            owner: ProfileMode?,
            view: InventoryView = player.openInventory,
        ): Boolean {
            val temporary = TemporaryProfileInventory(view)
            if (temporary.items.isEmpty() || !retaining.add(player)) {
                return true
            }

            try {
                val key = profileKeys[owner] ?: unassignedKey
                val saved = buffer(player, key, temporary.items)
                return saved != null &&
                    guardRecovery(player, false) {
                        // Paper returns these items when removing the player from the menu.
                        temporary.clearAnd {
                            player.persistentDataContainer.set(saved.key, PersistentDataType.BYTE_ARRAY, saved.bytes)
                        }
                        if (saved.key != key || key == unassignedKey) {
                            plugin.logger.warning("Retained unassigned temporary profile items for ${player.uniqueId}.")
                        }

                        true
                    }
            } finally {
                retaining.remove(player)
            }
        }

        @EventHandler(priority = EventPriority.MONITOR)
        fun onClose(event: InventoryCloseEvent) {
            val player = event.player as? Player ?: return
            if (actions.blocks(player)) {
                val state = profiles.state(player.uniqueId)
                retain(player, state.activeMode.takeIf { state.usableProfile }, event.view)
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
            val view = player.openInventory
            // Paper can return the default menu's cursor after quit without firing a close event.
            if (view.topInventory is CraftingInventory) {
                val state = profiles.state(player.uniqueId)
                retain(player, state.activeMode.takeIf { state.usableProfile }, view)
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

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        fun onModeChange(event: PlayerGameModeChangeEvent) {
            schedule(event.player)
        }

        @EventHandler(priority = EventPriority.MONITOR)
        fun onSlotChange(event: PlayerInventorySlotChangeEvent) {
            schedule(event.player)
        }

        fun schedule(player: Player) {
            if (!player.isOnline) {
                return
            }

            val hasRetainedItems = profileKeys.values.any(player.persistentDataContainer::has)
            if (!hasRetainedItems || !scheduled.add(player)) {
                return
            }

            plugin.server.scheduler.runTask(
                plugin,
                Runnable {
                    scheduled.remove(player)
                    if (plugin.server.getPlayer(player.uniqueId) === player && !player.isDead) {
                        restore(player)
                    }
                },
            )
        }

        // Paper inventory mutations and PDC serialization can throw different runtime exceptions.
        @Suppress("TooGenericExceptionCaught")
        private fun restore(player: Player) {
            if (actions.blocks(player)) {
                return
            }

            val state = profiles.state(player.uniqueId)
            val key = profileKeys[state.activeMode].takeIf { state.usableProfile } ?: return
            guardRecovery(player, Unit) {
                val items = read(player, key)
                if (items.isNotEmpty()) {
                    val inventory = player.inventory
                    val before = inventory.storageContents.map { it?.clone() }.toTypedArray()
                    try {
                        val remaining = items.mapNotNull { item -> inventory.addItem(item.clone())[0] }
                        if (remaining != items) {
                            write(player, key, remaining)
                        }
                    } catch (failure: RuntimeException) {
                        inventory.storageContents = before
                        throw failure
                    }
                }
            }
        }

        private fun buffer(
            player: Player,
            key: NamespacedKey,
            items: List<ItemStack>,
        ): BufferedItems? =
            guardRecovery(player, null) {
                BufferedItems(key, encode(read(player, key) + items))
            } ?: guardRecovery(player, null) {
                // Manual recovery stores only the new inputs and is never decoded automatically.
                BufferedItems(
                    recoveryKey("unassigned/${UUID.randomUUID()}"),
                    ItemStack.serializeItemsAsBytes(items),
                )
            }

        @Suppress("TooGenericExceptionCaught")
        private inline fun <T> guardRecovery(
            player: Player,
            fallback: T,
            action: () -> T,
        ): T =
            try {
                action()
            } catch (failure: RuntimeException) {
                val message = "Could not preserve temporary profile items for ${player.uniqueId}."
                plugin.logger.log(Level.WARNING, message, failure)
                fallback
            }
    }

private class BufferedItems(
    val key: NamespacedKey,
    val bytes: ByteArray,
)

private fun read(
    player: Player,
    key: NamespacedKey,
): List<ItemStack> {
    val data = player.persistentDataContainer
    if (!data.has(key)) {
        return emptyList()
    }

    val bytes = requireNotNull(data.get(key, PersistentDataType.BYTE_ARRAY))
    require(bytes.size <= PlayerProfileCodec.MAX_RECORD_BYTES)
    return ItemStack.deserializeItemsFromBytes(bytes).toList().also { items ->
        require(items.isNotEmpty() && items.none(ItemStack::isEmpty))
    }
}

private fun write(
    player: Player,
    key: NamespacedKey,
    items: List<ItemStack>,
) {
    val data = player.persistentDataContainer
    if (items.isEmpty()) {
        data.remove(key)
    } else {
        data.set(key, PersistentDataType.BYTE_ARRAY, encode(items))
    }
}

private fun encode(items: List<ItemStack>): ByteArray =
    ItemStack.serializeItemsAsBytes(items).also { require(it.size <= PlayerProfileCodec.MAX_RECORD_BYTES) }

private fun recoveryKey(profile: String): NamespacedKey =
    requireNotNull(NamespacedKey.fromString("sharecontrol:profiles_death_items_$profile"))

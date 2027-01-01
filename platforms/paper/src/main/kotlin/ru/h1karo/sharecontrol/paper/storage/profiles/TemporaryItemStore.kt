// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.storage.profiles

import org.bukkit.NamespacedKey
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import ru.h1karo.sharecontrol.core.profiles.ProfileMode
import ru.h1karo.sharecontrol.paper.diagnostics.PlayerStorageDiagnostics
import java.util.UUID
import java.util.logging.Logger

/** Holds the automatic queue and the manual archives in the player's PDC. */
internal class TemporaryItemStore private constructor(
    private val profileKeys: Map<ProfileMode, NamespacedKey>,
    private val unassignedKey: NamespacedKey,
    private val logger: () -> Logger,
    private val diagnostics: PlayerStorageDiagnostics,
    private val serialize: (List<ItemStack>) -> ByteArray,
    private val deserialize: (ByteArray) -> List<ItemStack>,
) {
    fun hasQueue(player: Player): Boolean = profileKeys.values.any(player.persistentDataContainer::has)

    fun capture(items: List<ItemStack>): ByteArray = serialize(items)

    fun archive(
        player: Player,
        owner: ProfileMode?,
        removed: List<ItemStack>,
    ) {
        val key = profileKeys[owner] ?: unassignedKey
        val archive = recoveryKey("unassigned/${UUID.randomUUID()}")
        val bytes = serialize(removed)
        player.persistentDataContainer.set(archive, PersistentDataType.BYTE_ARRAY, bytes)
        warnAfterCommit("Interrupted retention for ${player.uniqueId} from $key at $archive.")
    }

    enum class Destination {
        QUEUE,
        MANUAL,
    }

    /** Read after clearing, as a nested close can append to the same queue. */
    fun append(
        player: Player,
        owner: ProfileMode?,
        items: List<ItemStack>,
        inputs: ByteArray,
    ): Destination {
        val key = profileKeys[owner] ?: unassignedKey
        val saved = buffer(player, key, items, inputs)
        player.persistentDataContainer.set(saved.key, PersistentDataType.BYTE_ARRAY, saved.bytes)
        if (saved.key != key || key == unassignedKey) {
            warnAfterCommit(
                "Temporary profile items for ${player.uniqueId}: requested $key, saved to ${saved.key}.",
            )
            return Destination.MANUAL
        }

        return Destination.QUEUE
    }

    // Once PDC accepts an archive, a logging failure must never trigger slot restoration.
    @Suppress("TooGenericExceptionCaught")
    private fun warnAfterCommit(message: String) {
        try {
            logger().warning(message)
        } catch (_: RuntimeException) {
            // The archive remains authoritative.
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private fun buffer(
        player: Player,
        key: NamespacedKey,
        items: List<ItemStack>,
        inputs: ByteArray,
    ): BufferedItems =
        try {
            BufferedItems(key, encode(read(player, key) + items))
        } catch (failure: RuntimeException) {
            diagnostics.report("preserve temporary profile items", player.uniqueId, failure)
            // Manual recovery stores only the new inputs and is never decoded automatically.
            BufferedItems(recoveryKey("unassigned/${UUID.randomUUID()}"), inputs)
        }

    fun readQueue(
        player: Player,
        owner: ProfileMode,
    ): List<ItemStack> = read(player, profileKeys.getValue(owner))

    fun replaceQueue(
        player: Player,
        owner: ProfileMode,
        items: List<ItemStack>,
    ) {
        val key = profileKeys.getValue(owner)
        val data = player.persistentDataContainer
        if (items.isEmpty()) {
            data.remove(key)
        } else {
            data.set(key, PersistentDataType.BYTE_ARRAY, encode(items))
        }
    }

    private fun read(
        player: Player,
        key: NamespacedKey,
    ): List<ItemStack> {
        val data = player.persistentDataContainer
        if (!data.has(key)) {
            return emptyList()
        }

        val bytes = requireNotNull(data.get(key, PersistentDataType.BYTE_ARRAY))
        require(bytes.size <= MAX_QUEUE_BYTES)
        return deserialize(bytes).also { items ->
            require(items.isNotEmpty() && items.none(ItemStack::isEmpty))
        }
    }

    private fun encode(items: List<ItemStack>): ByteArray {
        val bytes = serialize(items)
        require(bytes.size <= MAX_QUEUE_BYTES)
        return bytes
    }

    private class BufferedItems(
        val key: NamespacedKey,
        val bytes: ByteArray,
    )

    companion object {
        private const val MAX_QUEUE_BYTES = 1_048_576

        fun create(
            logger: () -> Logger,
            serialize: (List<ItemStack>) -> ByteArray = { ItemStack.serializeItemsAsBytes(it) },
            deserialize: (ByteArray) -> List<ItemStack> = { ItemStack.deserializeItemsFromBytes(it).toList() },
        ): TemporaryItemStore =
            TemporaryItemStore(
                ProfileMode.entries.associateWith { mode -> recoveryKey(mode.name.lowercase()) },
                recoveryKey("unassigned"),
                logger,
                PlayerStorageDiagnostics(logger = logger),
                serialize,
                deserialize,
            )

        private fun recoveryKey(profile: String): NamespacedKey =
            requireNotNull(NamespacedKey.fromString("sharecontrol:profiles_death_items_$profile"))
    }
}

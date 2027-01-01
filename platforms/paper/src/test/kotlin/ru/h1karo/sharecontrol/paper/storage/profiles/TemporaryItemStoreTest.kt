// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.storage.profiles

import org.bukkit.NamespacedKey
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataContainer
import org.bukkit.persistence.PersistentDataType
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import ru.h1karo.sharecontrol.core.profiles.ProfileMode
import ru.h1karo.sharecontrol.paper.event.profiles.proxy
import java.util.UUID
import java.util.logging.LogRecord
import java.util.logging.Logger

internal class TemporaryItemStoreTest {
    private val queue = requireNotNull(NamespacedKey.fromString("sharecontrol:profiles_death_items_survival"))
    private val records = mutableMapOf<NamespacedKey, ByteArray>()
    private val warnings = mutableListOf<String>()
    private val logger =
        object : Logger("queue", null) {
            override fun log(record: LogRecord) {
                warnings += record.message
            }
        }
    private val data =
        proxy(PersistentDataContainer::class.java) { method, args ->
            val key = args.first() as NamespacedKey
            when (method) {
                "has" -> {
                    key in records
                }

                "get" -> {
                    records[key]?.clone()
                }

                "set" -> {
                    assertSame(PersistentDataType.BYTE_ARRAY, args[1])
                    records[key] = (args.last() as ByteArray).clone()
                }

                else -> {
                    error(method)
                }
            }
        }
    private val id = UUID.randomUUID()
    private val player =
        proxy(Player::class.java) { method, _ ->
            when (method) {
                "getPersistentDataContainer" -> data
                "getUniqueId" -> id
                else -> error(method)
            }
        }
    private val stack =
        object : ItemStack() {
            override fun isEmpty(): Boolean = false
        }
    private val batch = listOf<ItemStack>(stack)
    private var decoded = 0
    private var marker: Byte = 1
    private val store =
        TemporaryItemStore.create(
            logger = { logger },
            serialize = { items -> ByteArray(1_048_575 + items.size) { marker } },
            deserialize = { bytes ->
                decoded++
                assertEquals(1_048_576, bytes.size)
                batch
            },
        )

    @Test
    fun exactLimitRoundTripsAndOneExtraByteArchivesOnlyTheIncomingBatch() {
        val inputs = store.capture(batch)
        store.append(player, ProfileMode.SURVIVAL, batch, inputs)
        val before = records.getValue(queue).clone()
        assertEquals(1_048_576, before.size)
        assertSame(stack, store.readQueue(player, ProfileMode.SURVIVAL).single())
        assertEquals(1, decoded)

        marker = 2
        val incoming = store.capture(batch)
        store.append(player, ProfileMode.SURVIVAL, batch, incoming)
        assertArrayEquals(before, records.getValue(queue))
        val archive = records.keys.single { it != queue }
        val prefix = "sharecontrol:profiles_death_items_unassigned/"
        val suffix = UUID.fromString(archive.toString().removePrefix(prefix))
        assertEquals("$prefix$suffix", archive.toString())
        assertArrayEquals(incoming, records.getValue(archive))
        assertTrue(warnings.any { it.contains(archive.toString()) && it.contains(id.toString()) })

        records.remove(queue)
        assertTrue(store.readQueue(player, ProfileMode.SURVIVAL).isEmpty())
        assertFalse(store.hasQueue(player))
        assertEquals(2, decoded)
    }

    @Test
    fun oversizedQueueSurvivesReadAndReplacementRefusalWithoutDecoding() {
        val original = ByteArray(1_048_577) { 7 }
        records[queue] = original.clone()
        assertThrows<IllegalArgumentException> { store.readQueue(player, ProfileMode.SURVIVAL) }
        assertThrows<IllegalArgumentException> { store.replaceQueue(player, ProfileMode.SURVIVAL, batch + batch) }

        assertEquals(0, decoded)
        assertArrayEquals(original, records.getValue(queue))
    }
}

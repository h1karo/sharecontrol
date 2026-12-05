// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.storage.profiles

import org.bukkit.NamespacedKey
import org.bukkit.Server
import org.bukkit.entity.Player
import org.bukkit.persistence.PersistentDataContainer
import org.bukkit.persistence.PersistentDataType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import ru.h1karo.sharecontrol.core.profiles.InventorySnapshot
import ru.h1karo.sharecontrol.core.profiles.ProfileMode
import ru.h1karo.sharecontrol.core.profiles.ProfileRead
import ru.h1karo.sharecontrol.core.profiles.ProfileRecord
import ru.h1karo.sharecontrol.core.profiles.ProfileWrite
import java.lang.reflect.Method
import java.lang.reflect.Proxy
import java.util.UUID

internal class PaperPlayerProfilesTest {
    @Test
    fun writesAndReadsThePlayerOwnedRecordAndForcesPlayerSave() {
        val fixture = ProfileFixture()

        assertEquals(ProfileRead.Missing, fixture.store.read(fixture.playerId))
        assertEquals(ProfileWrite.WRITTEN, fixture.store.write(fixture.playerId, fixture.record))
        assertEquals(ProfileRead.Valid(fixture.record), fixture.store.read(fixture.playerId))
        assertEquals(1, fixture.saveCount)
    }

    @Test
    fun preservesUnsupportedBytesAndRefusesToReplaceThem() {
        val fixture = ProfileFixture()
        val unsupported = PlayerProfileCodec.encode(fixture.record).also { it[7] = 2 }
        fixture.data[fixture.profileKey] = unsupported

        assertEquals(ProfileRead.Unsupported, fixture.store.read(fixture.playerId))
        assertEquals(ProfileWrite.UNSUPPORTED, fixture.store.write(fixture.playerId, fixture.record))
        assertArrayBytesEqual(unsupported, fixture.data[fixture.profileKey] as ByteArray)
    }

    @Test
    fun preservesMalformedAndWrongTypeRecords() {
        val broken = ProfileFixture()
        val malformed = byteArrayOf(1, 2, 3)
        broken.data[broken.profileKey] = malformed

        assertEquals(ProfileRead.Corrupt, broken.store.read(broken.playerId))
        assertEquals(ProfileWrite.CORRUPT, broken.store.write(broken.playerId, broken.record))
        assertTrue(malformed.contentEquals(broken.data[broken.profileKey] as ByteArray))

        val wrongType = ProfileFixture()
        wrongType.data[wrongType.profileKey] = "preserve this value"

        assertEquals(ProfileRead.Corrupt, wrongType.store.read(wrongType.playerId))
        assertEquals(ProfileWrite.CORRUPT, wrongType.store.write(wrongType.playerId, wrongType.record))
        assertEquals("preserve this value", wrongType.data[wrongType.profileKey])
    }

    @Test
    fun persistsASeparateQuarantineMarkerWithoutChangingTheRawProfile() {
        val fixture = ProfileFixture()
        val rawRecord = byteArrayOf(5, 4, 3, 2, 1)
        fixture.data[fixture.profileKey] = rawRecord

        assertEquals(ProfileWrite.WRITTEN, fixture.store.quarantine(fixture.playerId))
        assertEquals(ProfileRead.Quarantined, fixture.store.read(fixture.playerId))
        assertArrayBytesEqual(rawRecord, fixture.data[fixture.profileKey] as ByteArray)
        assertTrue(fixture.data.containsKey(fixture.quarantineKey))
        assertEquals(1, fixture.saveCount)
    }

    @Test
    fun rollsBackMemoryWhenThePlayerSaveFailsAfterThePdcMutation() {
        val fixture = ProfileFixture()
        val original =
            PlayerProfileCodec.encode(
                fixture.record.copy(
                    generation = 1,
                ),
            )
        fixture.data[fixture.profileKey] = original
        fixture.failNextSave = true

        assertEquals(ProfileWrite.UNAVAILABLE, fixture.store.write(fixture.playerId, fixture.record))
        assertArrayBytesEqual(original, fixture.data[fixture.profileKey] as ByteArray)
        assertEquals(2, fixture.saveCount)
    }

    @Test
    fun restoresAnAbsentRecordWhenSavingAFailedFirstWrite() {
        val fixture = ProfileFixture()
        fixture.failNextSave = true

        assertEquals(ProfileWrite.UNAVAILABLE, fixture.store.write(fixture.playerId, fixture.record))
        assertFalse(fixture.data.containsKey(fixture.profileKey))
        assertEquals(2, fixture.saveCount)
    }

    private fun assertArrayBytesEqual(
        expected: ByteArray,
        actual: ByteArray,
    ) {
        assertTrue(expected.contentEquals(actual))
    }

    private inner class ProfileFixture {
        val playerId: UUID = UUID.fromString("00112233-4455-6677-8899-aabbccddeeff")
        val profileKey: NamespacedKey = NamespacedKey("sharecontrol", "player_profiles")
        val quarantineKey: NamespacedKey = NamespacedKey("sharecontrol", "profiles_quarantine")
        val data: LinkedHashMap<NamespacedKey, Any> = LinkedHashMap()
        var saveCount: Int = 0
        var failNextSave: Boolean = false

        private val container: PersistentDataContainer =
            proxy<PersistentDataContainer> { method, arguments ->
                val key = arguments?.getOrNull(0) as? NamespacedKey
                when (method.name) {
                    "has" -> {
                        if (arguments?.size == 1) {
                            data.containsKey(key)
                        } else {
                            valueMatchesType(data[key], arguments?.getOrNull(1))
                        }
                    }

                    "get" -> {
                        data[key].takeIf { valueMatchesType(it, arguments?.getOrNull(1)) }
                    }

                    "set" -> {
                        data[key!!] = requireNotNull(arguments.getOrNull(2))
                        null
                    }

                    "remove" -> {
                        data.remove(key)
                        null
                    }

                    "getKeys" -> {
                        data.keys.toSet()
                    }

                    "isEmpty" -> {
                        data.isEmpty()
                    }

                    else -> {
                        defaultValue(method.returnType)
                    }
                }
            }

        private val player: Player =
            proxy<Player> { method, _ ->
                when (method.name) {
                    "getPersistentDataContainer" -> {
                        container
                    }

                    "saveData" -> {
                        saveCount += 1
                        if (failNextSave) {
                            failNextSave = false
                            error("test save failure")
                        }
                        null
                    }

                    "getUniqueId" -> {
                        playerId
                    }

                    else -> {
                        defaultValue(method.returnType)
                    }
                }
            }

        private val server: Server =
            proxy<Server> { method, arguments ->
                if (method.name == "getPlayer" && arguments?.firstOrNull() == playerId) {
                    player
                } else {
                    defaultValue(method.returnType)
                }
            }

        val store: PaperPlayerProfiles = PaperPlayerProfiles(server, profileKey, quarantineKey)
        val record: ProfileRecord =
            ProfileRecord(
                activeMode = ProfileMode.SURVIVAL,
                generation = 0,
                inactive =
                    mapOf(
                        ProfileMode.CREATIVE to InventorySnapshot.empty(43),
                        ProfileMode.ADVENTURE to InventorySnapshot.empty(43),
                    ),
            )

        private fun valueMatchesType(
            value: Any?,
            type: Any?,
        ): Boolean =
            when (type) {
                PersistentDataType.BYTE_ARRAY -> value is ByteArray
                null -> value != null
                else -> value != null
            }
    }

    private inline fun <reified T : Any> proxy(noinline respond: (Method, Array<out Any?>?) -> Any?): T =
        Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, arguments ->
            when (method.name) {
                "toString" -> "Profile test proxy for ${T::class.java.simpleName}"
                "hashCode" -> System.identityHashCode(this)
                "equals" -> this === arguments?.firstOrNull()
                else -> respond(method, arguments)
            }
        } as T

    private fun defaultValue(type: Class<*>): Any? =
        when (type) {
            java.lang.Boolean.TYPE -> false
            java.lang.Byte.TYPE -> 0.toByte()
            java.lang.Short.TYPE -> 0.toShort()
            java.lang.Integer.TYPE -> 0
            java.lang.Long.TYPE -> 0L
            java.lang.Float.TYPE -> 0.0f
            java.lang.Double.TYPE -> 0.0
            java.lang.Character.TYPE -> 0.toChar()
            else -> null
        }
}

// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.storage.profiles

import net.kyori.adventure.nbt.BinaryTagIO
import net.kyori.adventure.nbt.CompoundBinaryTag
import org.bukkit.NamespacedKey
import org.bukkit.Server
import org.bukkit.entity.Player
import org.bukkit.persistence.PersistentDataContainer
import org.bukkit.persistence.PersistentDataType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import ru.h1karo.sharecontrol.core.profiles.PlayerProfiles
import ru.h1karo.sharecontrol.core.profiles.ProfileMode
import ru.h1karo.sharecontrol.core.profiles.ProfileRecord
import ru.h1karo.sharecontrol.core.profiles.ProfileRules
import ru.h1karo.sharecontrol.core.profiles.ProfileTransition
import ru.h1karo.sharecontrol.core.profiles.inventory.InventorySnapshot
import java.lang.reflect.Method
import java.lang.reflect.Proxy
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID

internal class PaperPlayerProfilesTest {
    @TempDir
    @Suppress("VarCouldBeVal")
    private lateinit var directory: Path

    @Test
    fun writesAndReadsThePlayerOwnedRecordAndForcesPlayerSave() {
        val fixture = ProfileFixture()

        assertEquals(PlayerProfiles.Read.Missing, fixture.store.read(fixture.playerId))
        assertEquals(PlayerProfiles.Write.WRITTEN, fixture.store.write(fixture.playerId, fixture.record))
        assertEquals(PlayerProfiles.Read.Valid(fixture.record), fixture.store.read(fixture.playerId))
        assertEquals(1, fixture.saveCount)
    }

    @Test
    fun preservesUnsupportedBytesAndRefusesToReplaceThem() {
        val fixture = ProfileFixture()
        val unsupported = PlayerProfileCodec.encode(fixture.record).also { it[7] = 2 }
        fixture.data[fixture.profileKey] = unsupported

        assertEquals(PlayerProfiles.Read.Unsupported, fixture.store.read(fixture.playerId))
        assertEquals(PlayerProfiles.Write.UNSUPPORTED, fixture.store.write(fixture.playerId, fixture.record))
        assertArrayBytesEqual(unsupported, fixture.data[fixture.profileKey] as ByteArray)
    }

    @Test
    fun preservesMalformedAndWrongTypeRecords() {
        val broken = ProfileFixture()
        val malformed = byteArrayOf(1, 2, 3)
        broken.data[broken.profileKey] = malformed

        assertEquals(PlayerProfiles.Read.Corrupt, broken.store.read(broken.playerId))
        assertEquals(PlayerProfiles.Write.CORRUPT, broken.store.write(broken.playerId, broken.record))
        assertTrue(malformed.contentEquals(broken.data[broken.profileKey] as ByteArray))

        val wrongType = ProfileFixture()
        wrongType.data[wrongType.profileKey] = "preserve this value"

        assertEquals(PlayerProfiles.Read.Corrupt, wrongType.store.read(wrongType.playerId))
        assertEquals(PlayerProfiles.Write.CORRUPT, wrongType.store.write(wrongType.playerId, wrongType.record))
        assertEquals("preserve this value", wrongType.data[wrongType.profileKey])
    }

    @Test
    fun persistsASeparateQuarantineMarkerWithoutChangingTheRawProfile() {
        val fixture = ProfileFixture()
        val rawRecord = byteArrayOf(5, 4, 3, 2, 1)
        fixture.data[fixture.profileKey] = rawRecord

        assertEquals(PlayerProfiles.Write.WRITTEN, fixture.store.quarantine(fixture.playerId))
        assertEquals(PlayerProfiles.Read.Quarantined, fixture.store.read(fixture.playerId))
        assertArrayBytesEqual(rawRecord, fixture.data[fixture.profileKey] as ByteArray)
        val marker = fixture.data[fixture.quarantineKey] as ByteArray
        assertArrayBytesEqual("5343515200000001".hexToByteArray(), marker)
        assertEquals(1, fixture.saveCount)
    }

    @Test
    fun preservesUnreadableQuarantineMarkersAndDistinguishesUnknownVersions() {
        val fixture = ProfileFixture()
        val invalid =
            mapOf(
                "53435152000000" to PlayerProfiles.Read.Corrupt,
                "534351520000000100" to PlayerProfiles.Read.Corrupt,
                "5343504600000001" to PlayerProfiles.Read.Corrupt,
                "5343515200000002" to PlayerProfiles.Read.Unsupported,
            )
        for ((bytes, outcome) in invalid) {
            val refusal =
                if (outcome == PlayerProfiles.Read.Unsupported) {
                    PlayerProfiles.Write.UNSUPPORTED
                } else {
                    PlayerProfiles.Write.CORRUPT
                }

            fixture.data[fixture.quarantineKey] = bytes.hexToByteArray()
            assertEquals(outcome, fixture.store.read(fixture.playerId))
            assertEquals(refusal, fixture.store.quarantine(fixture.playerId))
            assertArrayBytesEqual(bytes.hexToByteArray(), fixture.data[fixture.quarantineKey] as ByteArray)
        }

        assertEquals(0, fixture.saveCount)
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

        assertEquals(PlayerProfiles.Write.UNAVAILABLE, fixture.store.write(fixture.playerId, fixture.record))
        assertArrayBytesEqual(original, fixture.data[fixture.profileKey] as ByteArray)
        assertEquals(1, fixture.saveCount)
    }

    @Test
    fun restoresAnAbsentRecordWhenSavingAFailedFirstWrite() {
        val fixture = ProfileFixture()
        fixture.failNextSave = true

        assertEquals(PlayerProfiles.Write.UNAVAILABLE, fixture.store.write(fixture.playerId, fixture.record))
        assertFalse(fixture.data.containsKey(fixture.profileKey))
        assertEquals(1, fixture.saveCount)
    }

    @Test
    fun rejectsAnUnwrittenCheckpointWhenSavingIsDisabled() {
        val fixture = ProfileFixture()
        fixture.savingDisabled = true

        assertEquals(PlayerProfiles.Write.UNAVAILABLE, fixture.store.write(fixture.playerId, fixture.record))
        assertEquals(PlayerProfiles.Read.Missing, fixture.store.read(fixture.playerId))
        assertFalse(Files.exists(fixture.playerFile))
    }

    @Test
    fun rejectsAStaleGenerationWithTheSameActiveMode() {
        val fixture = ProfileFixture()
        assertEquals(PlayerProfiles.Write.WRITTEN, fixture.store.write(fixture.playerId, fixture.record))
        val original = Files.readAllBytes(fixture.playerFile)
        fixture.savingDisabled = true

        val next = fixture.record.copy(generation = fixture.record.generation + 1)
        assertEquals(PlayerProfiles.Write.UNAVAILABLE, fixture.store.write(fixture.playerId, next))
        assertEquals(PlayerProfiles.Read.Valid(fixture.record), fixture.store.read(fixture.playerId))
        assertArrayBytesEqual(original, Files.readAllBytes(fixture.playerFile))
    }

    @Test
    fun rejectsAStalePhaseEvenWhenTheGenerationMatches() {
        val fixture = ProfileFixture()
        val empty = InventorySnapshot.empty(43)
        val prepared = checkNotNull(ProfileRules.prepare(fixture.record, ProfileMode.CREATIVE, empty, empty))
        assertEquals(PlayerProfiles.Write.WRITTEN, fixture.store.write(fixture.playerId, prepared))

        val original = Files.readAllBytes(fixture.playerFile)
        val transition = checkNotNull(prepared.transition)
        val applied = prepared.copy(transition = transition.copy(phase = ProfileTransition.Phase.APPLIED))
        fixture.savingDisabled = true

        assertEquals(PlayerProfiles.Write.UNAVAILABLE, fixture.store.write(fixture.playerId, applied))
        assertEquals(PlayerProfiles.Read.Valid(prepared), fixture.store.read(fixture.playerId))
        assertArrayBytesEqual(original, Files.readAllBytes(fixture.playerFile))
    }

    @Test
    fun aPreviousSaveCannotConfirmAQuarantineMarker() {
        val fixture = ProfileFixture()
        assertEquals(PlayerProfiles.Write.WRITTEN, fixture.store.write(fixture.playerId, fixture.record))
        val original = Files.readAllBytes(fixture.playerFile)
        assertEquals(PlayerProfiles.Write.WRITTEN, fixture.store.quarantine(fixture.playerId))

        // Keep the marker in memory and in Paper's backup, with only the old record in the primary file.
        Files.copy(fixture.playerFile, fixture.playerFile.resolveSibling("${fixture.playerId}.dat_old"))
        Files.write(fixture.playerFile, original)
        fixture.savingDisabled = true

        assertEquals(PlayerProfiles.Write.UNAVAILABLE, fixture.store.quarantine(fixture.playerId))
        assertArrayBytesEqual(original, Files.readAllBytes(fixture.playerFile))
        assertEquals(PlayerProfiles.Read.Quarantined, fixture.store.read(fixture.playerId))
    }

    @Test
    fun removesAnUnwrittenQuarantineMarkerWithoutTouchingTheProfile() {
        val fixture = ProfileFixture()
        val rawRecord = byteArrayOf(5, 4, 3, 2, 1)
        fixture.data[fixture.profileKey] = rawRecord
        fixture.savingDisabled = true

        assertEquals(PlayerProfiles.Write.UNAVAILABLE, fixture.store.quarantine(fixture.playerId))
        assertFalse(fixture.data.containsKey(fixture.quarantineKey))
        assertArrayBytesEqual(rawRecord, fixture.data[fixture.profileKey] as ByteArray)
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
        var savingDisabled: Boolean = false

        private val levelDirectory: Path = Files.createTempDirectory(directory, "world")
        val playerFile: Path = levelDirectory.resolve("players/data/$playerId.dat")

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

                        if (!savingDisabled) {
                            saveData()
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

        val store = PaperPlayerProfiles(server, SavedPlayerProfiles(levelDirectory), profileKey, quarantineKey)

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

        private fun saveData() {
            Files.createDirectories(playerFile.parent)
            val values = CompoundBinaryTag.builder()
            for ((key, bytes) in data) {
                if (bytes is ByteArray) {
                    values.putByteArray(key.toString(), bytes)
                }
            }

            val player = CompoundBinaryTag.builder().put("BukkitValues", values.build()).build()
            BinaryTagIO.writer().write(player, playerFile, BinaryTagIO.Compression.GZIP)
        }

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

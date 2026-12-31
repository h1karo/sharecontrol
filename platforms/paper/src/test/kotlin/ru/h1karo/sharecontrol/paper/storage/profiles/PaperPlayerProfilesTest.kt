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
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import ru.h1karo.sharecontrol.core.profiles.PlayerProfiles
import ru.h1karo.sharecontrol.core.profiles.ProfileMode
import ru.h1karo.sharecontrol.core.profiles.ProfileRecord
import ru.h1karo.sharecontrol.core.profiles.ProfileRules
import ru.h1karo.sharecontrol.core.profiles.ProfileTransition
import ru.h1karo.sharecontrol.core.profiles.inventory.InventorySnapshot
import ru.h1karo.sharecontrol.paper.blocks.beds.refunds.storage.BedRefundSaves
import java.io.IOException
import java.lang.reflect.Method
import java.lang.reflect.Proxy
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import java.util.logging.LogRecord
import java.util.logging.Logger
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource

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
            assertEquals(refusal, fixture.store.write(fixture.playerId, fixture.record))
            assertEquals(refusal, fixture.store.quarantine(fixture.playerId))
            assertArrayBytesEqual(bytes.hexToByteArray(), fixture.data[fixture.quarantineKey] as ByteArray)
        }

        assertEquals(0, fixture.saveCount)
    }

    @Test
    fun offlineWriteCannotUseAnotherPlayersContainer() {
        val fixture = ProfileFixture()
        assertEquals(PlayerProfiles.Write.UNAVAILABLE, fixture.store.write(UUID.randomUUID(), fixture.record))
        assertTrue(fixture.data.isEmpty())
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
    fun aFailedRestorePreservesTheSaveFailureAndAttemptedBytes() {
        val fixture = ProfileFixture()
        val failure = IllegalStateException("test save failure")
        fixture.saveFailure = failure
        fixture.removeFailure = IllegalStateException("test rollback failure")

        assertEquals(PlayerProfiles.Write.UNAVAILABLE, fixture.store.write(fixture.playerId, fixture.record))
        assertArrayBytesEqual(PlayerProfileCodec.encode(fixture.record), fixture.data[fixture.profileKey] as ByteArray)
        val diagnostic = fixture.diagnostics.single()
        assertTrue(diagnostic.message.contains(fixture.playerId.toString()))
        assertTrue(diagnostic.thrown.cause === failure)
        assertTrue(failure.suppressed.isEmpty())
        val rollback = diagnostic.thrown.suppressed.single()
        assertEquals("test rollback failure", rollback.message)
    }

    @Test
    fun aPreviousSaveWarningCannotHideAFailedRestoreEvenWhenTheProviderReusesAnException() {
        val fixture = ProfileFixture()
        val failure = IllegalStateException("save unavailable")
        fixture.saveFailure = failure
        fixture.failLogging = true
        assertEquals(PlayerProfiles.Write.UNAVAILABLE, fixture.store.write(fixture.playerId, fixture.record))
        assertTrue(fixture.diagnostics.isEmpty())
        fixture.failLogging = false

        repeat(10) {
            assertEquals(PlayerProfiles.Write.UNAVAILABLE, fixture.store.write(fixture.playerId, fixture.record))
            assertFalse(fixture.data.containsKey(fixture.profileKey))
        }

        assertEquals(1, fixture.diagnostics.size)
        fixture.removeFailure = failure
        assertEquals(PlayerProfiles.Write.UNAVAILABLE, fixture.store.write(fixture.playerId, fixture.record))
        assertEquals(2, fixture.diagnostics.size)
        val warning = fixture.diagnostics.last()
        assertTrue(warning.thrown === failure)
        assertTrue(warning.message.contains("Restoring"))
        assertTrue(warning.message.contains(fixture.playerId.toString()))
        assertArrayBytesEqual(PlayerProfileCodec.encode(fixture.record), fixture.data[fixture.profileKey] as ByteArray)
    }

    @Test
    fun distinctSaveFailuresAreReportedDuringTheSameMinute() {
        val fixture = ProfileFixture()
        // Distinct messages can have the same JVM string hash.
        for (cause in listOf("device Aa", "device BB", "device Aa")) {
            fixture.saveFailure = IllegalStateException(cause)
            assertEquals(PlayerProfiles.Write.UNAVAILABLE, fixture.store.write(fixture.playerId, fixture.record))
        }

        assertEquals(listOf("device Aa", "device BB"), fixture.diagnostics.map { it.thrown.message })
        assertTrue(fixture.data.isEmpty())
    }

    @Test
    fun distinctMalformedSavesRemainVisibleBehindTheSameCheckpointFailure() {
        val fixture = ProfileFixture()
        for (detail in listOf("invalid list", "invalid compound", "invalid list")) {
            val read = IOException("Cannot read player data", IllegalArgumentException(detail))
            fixture.saveFailure = IllegalStateException("Cannot verify the primary player save", read)
            assertEquals(PlayerProfiles.Write.UNAVAILABLE, fixture.store.write(fixture.playerId, fixture.record))
        }

        val messages =
            fixture.diagnostics.map {
                val read = checkNotNull(it.thrown.cause)
                checkNotNull(read.cause).message
            }
        assertEquals(listOf("invalid list", "invalid compound"), messages)
        assertTrue(fixture.data.isEmpty())
    }

    @Test
    fun nestedSaveReadsReportOnlyAfterTheOuterOperationFinishes() {
        val fixture = ProfileFixture()
        val saves = BedRefundSaves(fixture.files, fixture.reporter)
        Files.createDirectories(fixture.playerFile.parent)
        Files.write(fixture.playerFile, byteArrayOf(1))

        saves.withDeferredDiagnostics {
            saves.withDeferredDiagnostics { reads ->
                val snapshot = reads.readAndCollectFailure(fixture.playerId)
                assertTrue(snapshot.failure is IOException)
            }

            assertTrue(fixture.diagnostics.isEmpty())
        }

        assertTrue(fixture.diagnostics.single().thrown is IOException)
    }

    @Test
    fun aNewRecoveryFailureIsReportedWithItsCauseEvenAfterAnEarlierWarning() {
        val fixture = ProfileFixture()
        val saves = BedRefundSaves(fixture.files, fixture.reporter)
        val primary = IOException("primary failed")
        val recovery = IllegalStateException("slot failure")
        saves.withDeferredDiagnostics { reads ->
            reads.recordFailure(fixture.playerId, primary)
            repeat(2) {
                reads.recordFailure(fixture.playerId, primary, rollback = recovery)
            }

            assertTrue(fixture.diagnostics.isEmpty())
        }

        assertEquals(2, fixture.diagnostics.size)
        val warning = fixture.diagnostics.last()
        assertTrue(warning.message.contains("inventory slot or receipt"))
        val diagnostic = warning.thrown
        assertTrue(diagnostic.cause === primary)
        assertTrue(diagnostic.suppressed.single() === recovery)
        assertTrue(primary.suppressed.isEmpty())
    }

    @Test
    fun aFailedDebitRestoreDoesNotAlterTheNextSaveFailure() {
        val fixture = ProfileFixture()
        val saves = BedRefundSaves(fixture.files, fixture.reporter)
        val key = NamespacedKey("sharecontrol", "debit")
        val bytes = byteArrayOf(1)
        val cause = IllegalArgumentException("write failed")
        val failure = IllegalStateException("save failed", cause)
        fixture.saveFailure = failure
        for (rollback in listOf(failure, IllegalStateException("restore failed"), null)) {
            fixture.data[key] = bytes
            fixture.setFailure = rollback
            val thrown =
                assertThrows(IllegalStateException::class.java) {
                    saves.retireDebit(fixture.player, key, bytes)
                }
            if (rollback == null) {
                assertTrue(thrown === failure)
                assertTrue(fixture.data[key] === bytes)
            } else {
                assertTrue(thrown.cause === failure)
                assertTrue(thrown.cause?.cause === cause)
                assertEquals(listOfNotNull(rollback.takeUnless { it === failure }), thrown.suppressed.toList())
                assertFalse(fixture.data.containsKey(key))
            }
            assertTrue(failure.suppressed.isEmpty())
        }
    }

    @Test
    fun aSharedOutageDoesNotRepeatEveryPlayersWarningOnEachPass() {
        val fixture = ProfileFixture()
        val failure = IllegalStateException("disk unavailable")
        val players = List(200) { UUID(0, it.toLong()) }

        repeat(3) {
            for (id in players) {
                fixture.reporter.report("read player profiles", id, failure)
            }
        }

        assertEquals(players.size, fixture.diagnostics.size)
        for ((id, warning) in players.zip(fixture.diagnostics)) {
            assertTrue(warning.message.contains(id.toString()))
        }
    }

    @Test
    fun failedContainerReadsAreReportedOncePerMinuteWithoutChangingStoredBytes() {
        val fixture = ProfileFixture()
        val original = PlayerProfileCodec.encode(fixture.record)
        fixture.data[fixture.profileKey] = original
        fixture.failRead = true

        repeat(2) {
            assertEquals(PlayerProfiles.Read.Unavailable, fixture.store.read(fixture.playerId))
        }

        val diagnostic = fixture.diagnostics.single()
        assertEquals("test read failure", diagnostic.thrown.message)
        fixture.time += 59.seconds
        assertEquals(PlayerProfiles.Read.Unavailable, fixture.store.read(fixture.playerId))
        assertEquals(1, fixture.diagnostics.size)
        fixture.time += 1.seconds
        assertEquals(PlayerProfiles.Read.Unavailable, fixture.store.read(fixture.playerId))
        assertEquals(2, fixture.diagnostics.size)
        assertArrayBytesEqual(original, fixture.data[fixture.profileKey] as ByteArray)
        assertEquals(0, fixture.saveCount)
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
        var saveFailure: RuntimeException? = null
        var setFailure: RuntimeException? = null
        var removeFailure: RuntimeException? = null
        var failLogging = false
        var failRead = false
        val time = TestTimeSource()
        val diagnostics = mutableListOf<LogRecord>()
        private val logger =
            object : Logger("profiles", null) {
                override fun log(record: LogRecord) {
                    check(!failLogging) { "logger unavailable" }
                    diagnostics += record
                }
            }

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
                        check(!failRead) { "test read failure" }
                        data[key].takeIf { valueMatchesType(it, arguments?.getOrNull(1)) }
                    }

                    "set" -> {
                        setFailure?.let { throw it }
                        data[key!!] = requireNotNull(arguments.getOrNull(2))
                        null
                    }

                    "remove" -> {
                        removeFailure?.let { throw it }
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

        val player: Player =
            proxy<Player> { method, _ ->
                when (method.name) {
                    "getPersistentDataContainer" -> {
                        container
                    }

                    "saveData" -> {
                        saveCount += 1
                        saveFailure?.let { throw it }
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

        val files = PlayerFiles { levelDirectory }
        val reporter = PlayerStorageDiagnostics(time) { logger }
        val store = PaperPlayerProfiles(server, files, profileKey, quarantineKey, reporter)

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

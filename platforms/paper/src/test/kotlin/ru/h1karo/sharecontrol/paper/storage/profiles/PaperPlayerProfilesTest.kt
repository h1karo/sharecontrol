// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.storage.profiles

import net.kyori.adventure.nbt.BinaryTagIO
import net.kyori.adventure.nbt.CompoundBinaryTag
import org.bukkit.NamespacedKey
import org.bukkit.Server
import org.bukkit.entity.Player
import org.bukkit.persistence.PersistentDataType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import ru.h1karo.sharecontrol.core.profiles.PlayerProfiles
import ru.h1karo.sharecontrol.core.profiles.PlayerProfiles.SaveException
import ru.h1karo.sharecontrol.core.profiles.PlayerProfiles.SaveException.Reason
import ru.h1karo.sharecontrol.core.profiles.ProfileMode
import ru.h1karo.sharecontrol.core.profiles.ProfileRecord
import ru.h1karo.sharecontrol.core.profiles.ProfileRules
import ru.h1karo.sharecontrol.core.profiles.ProfileTransition
import ru.h1karo.sharecontrol.core.profiles.inventory.InventorySnapshot
import ru.h1karo.sharecontrol.paper.blocks.beds.refunds.storage.BedRefundSaves
import ru.h1karo.sharecontrol.paper.diagnostics.PlayerStorageDiagnostics
import ru.h1karo.sharecontrol.paper.storage.saves.PlayerFiles
import ru.h1karo.sharecontrol.paper.testing.TestPersistentData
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
    fun playerIdentityDistinguishesSessionsWithTheSameId() {
        val session = ProfileFixture()
        val original = session.player
        val replacement = ProfileFixture().player

        assertEquals(original.uniqueId, replacement.uniqueId)
        assertTrue(original == session.player)
        assertEquals(System.identityHashCode(original), original.hashCode())
        assertFalse(original == replacement)
    }

    @Test
    fun writesAndReadsThePlayerOwnedRecordAndForcesPlayerSave() {
        val fixture = ProfileFixture()

        assertEquals(PlayerProfiles.Read.Missing, fixture.store.read(fixture.playerId))
        fixture.store.write(fixture.playerId, fixture.record)
        assertEquals(PlayerProfiles.Read.Valid(fixture.record), fixture.store.read(fixture.playerId))
        assertEquals(1, fixture.saveCount)
    }

    @Test
    fun preservesUnsupportedBytesAndRefusesToReplaceThem() {
        val fixture = ProfileFixture()
        val unsupported = oldRecord().also { it[7] = 2 }
        fixture.data.putBytes(fixture.profileKey, unsupported)

        assertEquals(PlayerProfiles.Read.Unsupported, fixture.store.read(fixture.playerId))
        assertFailure(Reason.UNSUPPORTED) { fixture.store.write(fixture.playerId, fixture.record) }
        assertArrayBytesEqual(unsupported, fixture.data.bytes(fixture.profileKey))
    }

    @Test
    fun preservesMalformedAndWrongTypeRecords() {
        val broken = ProfileFixture()
        val valid = oldRecord()
        val badMagic = valid.copyOf().also { it[0] = 0 }
        for (malformed in listOf(badMagic, valid.copyOf(valid.size - 1), valid + byteArrayOf(0))) {
            broken.data.putBytes(broken.profileKey, malformed)

            assertEquals(PlayerProfiles.Read.Corrupt, broken.store.read(broken.playerId))
            assertFailure(Reason.CORRUPT) { broken.store.write(broken.playerId, broken.record) }
            assertArrayBytesEqual(malformed, broken.data.bytes(broken.profileKey))
        }

        val wrongType = ProfileFixture()
        wrongType.data.putString(wrongType.profileKey, "preserve this value")

        assertEquals(PlayerProfiles.Read.Corrupt, wrongType.store.read(wrongType.playerId))
        assertFailure(Reason.CORRUPT) { wrongType.store.write(wrongType.playerId, wrongType.record) }
        assertEquals("preserve this value", wrongType.data.string(wrongType.profileKey))
    }

    @Test
    fun persistsASeparateQuarantineMarkerWithoutChangingTheRawProfile() {
        val fixture = ProfileFixture()
        val rawRecord = byteArrayOf(5, 4, 3, 2, 1)
        fixture.data.putBytes(fixture.profileKey, rawRecord)

        fixture.store.quarantine(fixture.playerId)
        assertEquals(PlayerProfiles.Read.Quarantined, fixture.store.read(fixture.playerId))
        assertArrayBytesEqual(rawRecord, fixture.data.bytes(fixture.profileKey))
        val marker = fixture.data.bytes(fixture.quarantineKey)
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
                    Reason.UNSUPPORTED
                } else {
                    Reason.CORRUPT
                }

            fixture.data.putBytes(fixture.quarantineKey, bytes.hexToByteArray())
            assertEquals(outcome, fixture.store.read(fixture.playerId))
            assertFailure(refusal) { fixture.store.write(fixture.playerId, fixture.record) }
            assertFailure(refusal) { fixture.store.quarantine(fixture.playerId) }
            assertArrayBytesEqual(bytes.hexToByteArray(), fixture.data.bytes(fixture.quarantineKey))
        }

        assertEquals(0, fixture.saveCount)
    }

    @Test
    fun offlineWriteCannotUseAnotherPlayersContainer() {
        val fixture = ProfileFixture()
        assertFailure(Reason.UNAVAILABLE) { fixture.store.write(UUID.randomUUID(), fixture.record) }
        assertTrue(fixture.container.isEmpty)
        assertEquals(0, fixture.saveCount)
    }

    @Test
    fun refusesAReplacementBetweenAdmissionAndMutation() {
        val fixture = ProfileFixture()
        val replacement = PlayerProfileCodec.encode(fixture.record.copy(generation = 2))
        fixture.data.putBytes(fixture.profileKey, oldRecord())
        fixture.afterRead = { fixture.data.putBytes(fixture.profileKey, replacement) }

        assertFailure(Reason.CHANGED) { fixture.store.write(fixture.playerId, fixture.record) }
        assertArrayBytesEqual(replacement, fixture.data.bytes(fixture.profileKey))
        assertEquals(0, fixture.saveCount)
    }

    @Test
    fun rollbackLeavesAReplacementMadeDuringSaveIntact() {
        val fixture = ProfileFixture()
        val replacement = oldRecord()
        fixture.onSave = { fixture.data.putBytes(fixture.profileKey, replacement) }
        fixture.failNextSave = true

        assertFailure(Reason.UNAVAILABLE) { fixture.store.write(fixture.playerId, fixture.record) }
        assertArrayBytesEqual(replacement, fixture.data.bytes(fixture.profileKey))
    }

    @Test
    fun malformedPrimaryPreservesTheReadAndRollbackFailures() {
        val fixture = ProfileFixture()
        fixture.savingDisabled = true
        Files.createDirectories(fixture.playerFile.parent)
        Files.write(fixture.playerFile, byteArrayOf(1))
        fixture.removeFailure = IllegalStateException("cannot remove marker")

        val problem = assertFailure(Reason.UNCONFIRMED) { fixture.store.quarantine(fixture.playerId) }
        assertTrue(problem.cause is IOException)
        assertTrue(problem.suppressed.single() === fixture.removeFailure)
        assertArrayBytesEqual("5343515200000001".hexToByteArray(), fixture.data.bytes(fixture.quarantineKey))
        assertArrayBytesEqual(byteArrayOf(1), Files.readAllBytes(fixture.playerFile))
    }

    // Version one accepts inactive modes in any order. Re-encoding would sort them.
    private fun oldRecord(): ByteArray {
        val header = "534350460000000103000000000000000003"
        val empty = "010001ffffffff00000000000000000000000000"
        val profiles = "02$empty" + "01$empty" + "00$empty"
        val quarantine = "010001ffffffff08000000000000000000000000"
        return (header + profiles + "00" + quarantine + "010002c3a9ffffffff00000001000101").hexToByteArray()
    }

    @Test
    fun rollsBackMemoryWhenThePlayerSaveFailsAfterThePdcMutation() {
        val fixture = ProfileFixture()
        val original = oldRecord()
        fixture.data.putBytes(fixture.profileKey, original)
        fixture.failNextSave = true

        assertFailure(Reason.UNAVAILABLE) { fixture.store.write(fixture.playerId, fixture.record) }
        assertArrayBytesEqual(original, fixture.data.bytes(fixture.profileKey))
        assertEquals(1, fixture.saveCount)
    }

    @Test
    fun aFailedRestorePreservesTheSaveFailureAndAttemptedBytes() {
        val fixture = ProfileFixture()
        val failure = IllegalStateException("test save failure")
        fixture.saveFailure = failure
        fixture.removeFailure = IllegalStateException("test rollback failure")

        val problem = assertFailure(Reason.UNAVAILABLE) { fixture.store.write(fixture.playerId, fixture.record) }
        assertTrue(problem.cause === failure)
        assertTrue(problem.suppressed.single() === fixture.removeFailure)
        assertArrayBytesEqual(PlayerProfileCodec.encode(fixture.record), fixture.data.bytes(fixture.profileKey))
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
        assertFailure(Reason.UNAVAILABLE) { fixture.store.write(fixture.playerId, fixture.record) }
        assertTrue(fixture.diagnostics.isEmpty())
        fixture.failLogging = false

        repeat(10) {
            assertFailure(Reason.UNAVAILABLE) { fixture.store.write(fixture.playerId, fixture.record) }
            assertFalse(fixture.data.has(fixture.profileKey))
        }

        assertEquals(1, fixture.diagnostics.size)
        fixture.removeFailure = failure
        assertFailure(Reason.UNAVAILABLE) { fixture.store.write(fixture.playerId, fixture.record) }
        assertEquals(2, fixture.diagnostics.size)
        val warning = fixture.diagnostics.last()
        assertTrue(warning.thrown === failure)
        assertTrue(warning.message.contains("Restoring"))
        assertTrue(warning.message.contains(fixture.playerId.toString()))
        assertArrayBytesEqual(PlayerProfileCodec.encode(fixture.record), fixture.data.bytes(fixture.profileKey))
    }

    @Test
    fun profileAndMarkerShareOneCheckpointWarningButKeepIndependentFailures() {
        val fixture = ProfileFixture()
        val failure = IllegalStateException("save unavailable")
        fixture.saveFailure = failure

        val write = assertFailure(Reason.UNAVAILABLE) { fixture.store.write(fixture.playerId, fixture.record) }
        val marker = assertFailure(Reason.UNAVAILABLE) { fixture.store.quarantine(fixture.playerId) }
        assertTrue(write.cause === failure)
        assertTrue(marker.cause === failure)
        assertTrue(fixture.diagnostics.single().thrown === failure)
        assertTrue(fixture.container.isEmpty)

        fixture.removeFailure = IllegalStateException("restore failed")
        val next = assertFailure(Reason.UNAVAILABLE) { fixture.store.quarantine(fixture.playerId) }
        assertTrue(next.cause === failure)
        assertTrue(next.suppressed.single() === fixture.removeFailure)
        assertTrue(marker.suppressed.isEmpty())
        assertEquals(2, fixture.diagnostics.size)
        val diagnostic = fixture.diagnostics.last().thrown
        assertTrue(diagnostic.suppressed.single() === fixture.removeFailure)
    }

    @Test
    fun distinctSaveFailuresAreReportedDuringTheSameMinute() {
        val fixture = ProfileFixture()
        // Distinct messages can have the same JVM string hash.
        for (cause in listOf("device Aa", "device BB", "device Aa")) {
            fixture.saveFailure = IllegalStateException(cause)
            assertFailure(Reason.UNAVAILABLE) { fixture.store.write(fixture.playerId, fixture.record) }
        }

        assertEquals(listOf("device Aa", "device BB"), fixture.diagnostics.map { it.thrown.message })
        assertTrue(fixture.container.isEmpty)
    }

    @Test
    fun distinctMalformedSavesRemainVisibleBehindTheSameCheckpointFailure() {
        val fixture = ProfileFixture()
        for (detail in listOf("invalid list", "invalid compound", "invalid list")) {
            val read = IOException("Cannot read player data", IllegalArgumentException(detail))
            fixture.saveFailure = IllegalStateException("Cannot verify the primary player save", read)
            assertFailure(Reason.UNAVAILABLE) { fixture.store.write(fixture.playerId, fixture.record) }
        }

        val messages =
            fixture.diagnostics.map {
                val read = checkNotNull(it.thrown.cause)
                checkNotNull(read.cause).message
            }
        assertEquals(listOf("invalid list", "invalid compound"), messages)
        assertTrue(fixture.container.isEmpty)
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
            fixture.data.putBytes(key, bytes)
            fixture.setFailure = rollback
            val thrown =
                assertThrows(IllegalStateException::class.java) {
                    saves.retireDebit(fixture.player, key, bytes)
                }
            if (rollback == null) {
                assertTrue(thrown === failure)
                assertTrue(fixture.data.bytes(key) === bytes)
            } else {
                assertTrue(thrown.cause === failure)
                assertTrue(thrown.cause?.cause === cause)
                assertEquals(listOfNotNull(rollback.takeUnless { it === failure }), thrown.suppressed.toList())
                assertFalse(fixture.data.has(key))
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
        fixture.data.putBytes(fixture.profileKey, original)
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
        assertArrayBytesEqual(original, fixture.data.bytes(fixture.profileKey))
        assertEquals(0, fixture.saveCount)
    }

    @Test
    fun restoresAnAbsentRecordWhenSavingAFailedFirstWrite() {
        val fixture = ProfileFixture()
        fixture.failNextSave = true

        assertFailure(Reason.UNAVAILABLE) { fixture.store.write(fixture.playerId, fixture.record) }
        assertFalse(fixture.data.has(fixture.profileKey))
        assertEquals(1, fixture.saveCount)
    }

    @Test
    fun rejectsAnUnwrittenCheckpointWhenSavingIsDisabled() {
        val fixture = ProfileFixture()
        fixture.savingDisabled = true

        assertFailure(Reason.UNCONFIRMED) { fixture.store.write(fixture.playerId, fixture.record) }
        assertEquals(PlayerProfiles.Read.Missing, fixture.store.read(fixture.playerId))
        assertFalse(Files.exists(fixture.playerFile))
    }

    @Test
    fun rejectsAStaleGenerationWithTheSameActiveMode() {
        val fixture = ProfileFixture()
        fixture.store.write(fixture.playerId, fixture.record)
        val original = Files.readAllBytes(fixture.playerFile)
        fixture.savingDisabled = true

        val next = fixture.record.copy(generation = fixture.record.generation + 1)
        assertFailure(Reason.UNCONFIRMED) { fixture.store.write(fixture.playerId, next) }
        assertEquals(PlayerProfiles.Read.Valid(fixture.record), fixture.store.read(fixture.playerId))
        assertArrayBytesEqual(original, Files.readAllBytes(fixture.playerFile))
    }

    @Test
    fun rejectsAStalePhaseEvenWhenTheGenerationMatches() {
        val fixture = ProfileFixture()
        val empty = InventorySnapshot.empty(43)
        val target = checkNotNull(ProfileRules.findTarget(fixture.record, ProfileMode.CREATIVE, empty.slots.size))
        val decision = ProfileRules.prepare(fixture.record, target, empty)
        check(decision is ProfileRules.Preparation.Prepared)
        val prepared = decision.record
        fixture.store.write(fixture.playerId, prepared)

        val original = Files.readAllBytes(fixture.playerFile)
        val transition = checkNotNull(prepared.transition)
        val applied = prepared.copy(transition = transition.copy(phase = ProfileTransition.Phase.APPLIED))
        fixture.savingDisabled = true

        assertFailure(Reason.UNCONFIRMED) { fixture.store.write(fixture.playerId, applied) }
        assertEquals(PlayerProfiles.Read.Valid(prepared), fixture.store.read(fixture.playerId))
        assertArrayBytesEqual(original, Files.readAllBytes(fixture.playerFile))
    }

    @Test
    fun aPreviousSaveCannotConfirmAQuarantineMarker() {
        val fixture = ProfileFixture()
        fixture.store.write(fixture.playerId, fixture.record)
        val original = Files.readAllBytes(fixture.playerFile)
        fixture.store.quarantine(fixture.playerId)

        // Keep the marker in memory and in Paper's backup, with only the old record in the primary file.
        Files.copy(fixture.playerFile, fixture.playerFile.resolveSibling("${fixture.playerId}.dat_old"))
        Files.write(fixture.playerFile, original)
        fixture.savingDisabled = true

        assertFailure(Reason.UNCONFIRMED) { fixture.store.quarantine(fixture.playerId) }
        assertArrayBytesEqual(original, Files.readAllBytes(fixture.playerFile))
        assertEquals(PlayerProfiles.Read.Quarantined, fixture.store.read(fixture.playerId))
    }

    @Test
    fun removesAnUnwrittenQuarantineMarkerWithoutTouchingTheProfile() {
        val fixture = ProfileFixture()
        val rawRecord = byteArrayOf(5, 4, 3, 2, 1)
        fixture.data.putBytes(fixture.profileKey, rawRecord)
        fixture.savingDisabled = true

        assertFailure(Reason.UNCONFIRMED) { fixture.store.quarantine(fixture.playerId) }
        assertFalse(fixture.data.has(fixture.quarantineKey))
        assertArrayBytesEqual(rawRecord, fixture.data.bytes(fixture.profileKey))
    }

    private fun assertFailure(
        reason: Reason,
        save: () -> Unit,
    ): SaveException {
        val failure = assertThrows(SaveException::class.java) { save() }
        assertEquals(reason, failure.reason)
        return failure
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
        val data: TestPersistentData = PlayerData()
        var saveCount: Int = 0
        var afterRead: (() -> Unit)? = null
        var onSave: (() -> Unit)? = null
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

        val container = data.container()

        private inner class PlayerData : TestPersistentData() {
            override fun read(
                key: NamespacedKey,
                type: PersistentDataType<*, *>,
            ): Any? {
                check(!failRead) { "test read failure" }
                val value = super.read(key, type)
                val callback = afterRead
                afterRead = null
                callback?.invoke()
                return value
            }

            override fun write(
                key: NamespacedKey,
                type: PersistentDataType<*, *>,
                value: Any,
            ) {
                setFailure?.let { throw it }
                super.write(key, type, value)
            }

            override fun remove(key: NamespacedKey) {
                removeFailure?.let { throw it }
                super.remove(key)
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
                        onSave?.invoke()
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
            for (key in container.keys) {
                if (container.has(key, PersistentDataType.BYTE_ARRAY)) {
                    values.putByteArray(key.toString(), data.bytes(key))
                }
            }

            val player = CompoundBinaryTag.builder().put("BukkitValues", values.build()).build()
            BinaryTagIO.writer().write(player, playerFile, BinaryTagIO.Compression.GZIP)
        }
    }

    private inline fun <reified T : Any> proxy(noinline respond: (Method, Array<out Any?>?) -> Any?): T =
        Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { instance, method, arguments ->
            when (method.name) {
                "toString" -> "Profile test proxy for ${T::class.java.simpleName}"
                "hashCode" -> System.identityHashCode(instance)
                "equals" -> instance === arguments?.firstOrNull()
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

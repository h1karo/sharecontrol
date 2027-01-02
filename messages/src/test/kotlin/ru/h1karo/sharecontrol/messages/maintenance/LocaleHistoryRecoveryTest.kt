// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.messages.maintenance

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledOnOs
import org.junit.jupiter.api.condition.OS
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import ru.h1karo.sharecontrol.messages.ReferenceTemplate
import ru.h1karo.sharecontrol.messages.files.publishLocaleBackup
import ru.h1karo.sharecontrol.messages.files.publishLocaleFile
import ru.h1karo.sharecontrol.messages.history.LocaleHistoryCodec
import ru.h1karo.sharecontrol.messages.history.LocaleMetadata
import ru.h1karo.sharecontrol.messages.history.LocaleMetadataStore
import ru.h1karo.sharecontrol.messages.history.ReferenceSnapshot
import ru.h1karo.sharecontrol.messages.maintenance.report.lines
import ru.h1karo.sharecontrol.messages.maintenance.report.reportLines
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.util.logging.LogRecord
import java.util.logging.Logger

internal class LocaleHistoryRecoveryTest {
    @TempDir
    lateinit var root: Path

    private val history: Path
        get() = root.resolve("locale-history.properties")

    private val english =
        mapOf("base.one" to ReferenceTemplate("Hello", emptySet()), "base.two" to ReferenceTemplate("New", emptySet()))
    private val key = LocaleApprovalScope.Key("base.one")
    private val unsupported = "version=2\r\napproval.es.base.two=unknown\r\n".toByteArray()

    private fun service(
        logger: Logger = Logger.getAnonymousLogger(),
        publishBackup: (Path, ByteArray) -> Unit = ::publishLocaleBackup,
        publish: (Path, ByteArray?, ByteArray) -> Unit = ::publishLocaleFile,
    ): LocaleMaintenance {
        val store = LocaleMetadataStore(root, logger, publishBackup, publish)
        return LocaleMaintenance(root, english, store, logger)
    }

    private fun backups(): List<Path> = Files.newDirectoryStream(root, "locale-history.*.bak").use { it.toList() }

    private fun install(): Path =
        Files.writeString(Files.createDirectories(root.resolve("locales")).resolve("es.properties"), "base.one=Hola\n")

    @Test
    fun onlyAnApprovalWithEligibleChangesResetsInvalidHistory() {
        val catalog = install()
        Files.write(history, unsupported)
        val running = service()
        assertTrue(reportLines(running.check("es")).any { it.key == "history-gap" })
        assertEquals("0", reportLines(running.approve("es", LocaleApprovalScope.All)).last().arguments["count"])
        assertArrayEquals(unsupported, Files.readAllBytes(history))
        assertTrue(backups().isEmpty())

        assertEquals("1", reportLines(running.approve("es", key)).last().arguments["count"])
        assertArrayEquals(unsupported, Files.readAllBytes(backups().single()))
        val saved = LocaleHistoryCodec.decode(Files.readAllBytes(history))
        assertEquals(setOf("es.base.one"), saved.approvals.keys)
        assertEquals("0", reportLines(service().approve("es", key)).last().arguments["count"])
        assertEquals("base.one=Hola\n", Files.readString(catalog))
    }

    @ParameterizedTest
    @ValueSource(strings = ["", "abc", "A", "g"])
    fun explicitApprovalPreservesHistoryWithADamagedFingerprint(fragment: String) {
        install()
        val running = service()
        running.recordStartedReference()
        val digest = if (fragment.length == 1) fragment.repeat(64) else fragment
        val damaged = Files.readString(history) + "approval.es.base.one=$digest\n"
        Files.writeString(history, damaged)

        assertEquals("1", reportLines(running.approve("es", key)).last().arguments["count"])
        assertArrayEquals(damaged.toByteArray(), Files.readAllBytes(backups().single()))
        assertEquals("0", reportLines(service().approve("es", key)).last().arguments["count"])
    }

    @Test
    fun staleApprovalsRemainReadableWithoutAnInstalledCatalogAndReopenAfterALocalEdit() {
        val catalog = install()
        val running = service()
        assertEquals("1", reportLines(running.approve("es", key)).last().arguments["count"])
        val saved = Files.readString(history) + "extension.note=extra\n"
        Files.writeString(history, saved)
        Files.delete(catalog)
        service().recordStartedReference()
        assertEquals(saved, Files.readString(history))

        Files.writeString(catalog, "base.one=Editado\n")
        val reopened = service()
        reopened.recordStartedReference()
        assertTrue(reportLines(reopened.check("es")).any { it.key == "local-review" })
        assertEquals(saved, Files.readString(history))
        assertTrue(backups().isEmpty())
    }

    @Test
    fun matchingCurrentReferenceCannotHideLossOfThePreviousSnapshot() {
        val older = requireNotNull(javaClass.getResource("/history/v1.properties")).readBytes()
        Files.write(history, older)
        val current = mapOf("base.one" to ReferenceTemplate("Revised", emptySet()))
        val running = LocaleMaintenance(root, current, Logger.getAnonymousLogger())
        running.recordStartedReference()
        val rotated = Files.readAllLines(history)
        assertTrue(rotated.contains("review.text.base.one=Hello"))
        assertTrue(rotated.contains("removed.text.base.two=World"))
        assertTrue(backups().isEmpty())

        val remaining = rotated.filterNot { it.startsWith("previous.") }
        val damaged = remaining.joinToString("\n", postfix = "\n").toByteArray()
        Files.write(history, damaged)
        running.recordStartedReference()

        assertArrayEquals(damaged, Files.readAllBytes(backups().single()))
        assertEquals(LocaleMetadata(ReferenceSnapshot(current)), LocaleHistoryCodec.decode(Files.readAllBytes(history)))
    }

    @Test
    fun reviewForAMissingKeyIsPreservedBeforeRotation() {
        val valid = olderReviewAndRemoval()
        val invalid =
            valid
                .replace("review.text.base.one", "review.text.absent")
                .replace("review.parameters.base.one", "review.parameters.absent")
        Files.writeString(history, invalid)
        service().recordStartedReference()

        assertArrayEquals(invalid.toByteArray(), Files.readAllBytes(backups().single()))
        assertEquals(LocaleMetadata(ReferenceSnapshot(english)), LocaleHistoryCodec.decode(Files.readAllBytes(history)))
    }

    @Test
    fun removalForACurrentKeyIsPreservedBeforeRotation() {
        val valid = olderReviewAndRemoval()
        val invalid =
            valid
                .replace("removed.text.base.two", "removed.text.base.extra")
                .replace("removed.parameters.base.two", "removed.parameters.base.extra")
        Files.writeString(history, invalid)
        service().recordStartedReference()

        assertArrayEquals(invalid.toByteArray(), Files.readAllBytes(backups().single()))
        assertEquals(LocaleMetadata(ReferenceSnapshot(english)), LocaleHistoryCodec.decode(Files.readAllBytes(history)))
    }

    private fun olderReviewAndRemoval(): String {
        val older = requireNotNull(javaClass.getResource("/history/v1.properties")).readBytes()
        Files.write(history, older)
        val changed = mapOf("base.one" to ReferenceTemplate("Revised", emptySet()))
        val later = changed + ("base.extra" to ReferenceTemplate("Added", emptySet()))
        val logger = Logger.getAnonymousLogger()
        LocaleMaintenance(root, changed, logger).recordStartedReference()
        LocaleMaintenance(root, later, logger).recordStartedReference()
        val saved = Files.readString(history)
        val valid = LocaleHistoryCodec.decode(saved.toByteArray())
        assertEquals("Hello", valid.reviewFrom["base.one"]?.text)
        assertEquals("World", valid.removed["base.two"]?.text)
        assertTrue(backups().isEmpty())
        return saved
    }

    @Test
    fun invalidReferenceAndMalformedBytesBothRequireExactIndependentCopies() {
        val older = requireNotNull(javaClass.getResource("/history/v1.properties")).readBytes()
        val invalid = older.decodeToString().replace("World", "Edited").toByteArray()
        val malformed = byteArrayOf(0xc3.toByte(), 0x28)
        Files.write(history, invalid)
        service().recordStartedReference()
        val first = backups().single()
        assertArrayEquals(invalid, Files.readAllBytes(first))
        assertEquals(LocaleMetadata(ReferenceSnapshot(english)), LocaleHistoryCodec.decode(Files.readAllBytes(history)))

        Files.write(history, malformed)
        service().recordStartedReference()
        assertArrayEquals(invalid, Files.readAllBytes(first))
        assertArrayEquals(malformed, Files.readAllBytes(backups().single { it != first }))
        assertEquals(LocaleMetadata(ReferenceSnapshot(english)), LocaleHistoryCodec.decode(Files.readAllBytes(history)))
    }

    @Test
    fun brokenLoggingCannotAbortStartupOrChangeTheApprovalResult() {
        val records = mutableListOf<LogRecord>()
        val broken =
            object : Logger(null, null) {
                override fun log(record: LogRecord) {
                    records += record
                    error("Handler failed")
                }
            }
        val running = LocaleMaintenance(root, english, broken)
        val completion = LocaleStartupCompletion(running, broken)
        install()
        Files.write(history, unsupported)
        completion.onStarted()
        assertEquals(LocaleMetadata(ReferenceSnapshot(english)), LocaleHistoryCodec.decode(Files.readAllBytes(history)))

        Files.write(history, unsupported)
        assertEquals("1", reportLines(running.approve("es", key)).last().arguments["count"])
        assertEquals("0", reportLines(running.approve("es", key)).last().arguments["count"])
        Files.delete(history)
        Files.createDirectory(history)
        completion.onStarted()
        val refused = assertThrows(LocaleMaintenanceException::class.java) { running.approve("es", key) }.lines()
        assertTrue(refused.any { it.key == "file-error" })
        assertEquals("0", refused.last().arguments["count"])
        val failure = records.last().thrown
        assertTrue(failure is IOException)
        assertEquals("Handler failed", failure.suppressed.single().message)
    }

    @Test
    fun interruptedBackupNeverPublishesPartialBytes() {
        Files.write(history, unsupported)
        val interrupt: (Path, ByteArray) -> Unit = { path, bytes ->
            publishLocaleBackup(path, bytes) { staged ->
                Files.writeString(staged, "partial")
                throw IOException("Interrupted backup")
            }
        }
        val running = service(publishBackup = interrupt)

        val failure = assertThrows(IOException::class.java) { running.recordStartedReference() }
        assertEquals("Interrupted backup", failure.cause?.message)
        assertTrue(backups().isEmpty())
        assertArrayEquals(unsupported, Files.readAllBytes(history))
    }

    @Test
    fun backupCollisionPreservesTheExistingCopyAndRefusesApproval() {
        install()
        Files.write(history, unsupported)
        val collide: (Path, ByteArray) -> Unit = { path, bytes ->
            Files.createFile(path)
            Files.writeString(path, "Earlier backup")
            publishLocaleBackup(path, bytes)
        }
        val running = service(publishBackup = collide)

        val result = assertThrows(LocaleMaintenanceException::class.java) { running.approve("es", key) }.lines()
        assertTrue(result.any { it.key == "file-error" })
        assertEquals("0", result.last().arguments["count"])
        val earlier = backups().single()
        assertEquals("Earlier backup", Files.readString(earlier))
        assertArrayEquals(unsupported, Files.readAllBytes(history))

        assertEquals("1", reportLines(service().approve("es", key)).last().arguments["count"])
        assertArrayEquals(unsupported, Files.readAllBytes(backups().single { it != earlier }))
        assertEquals("Earlier backup", Files.readString(earlier))
    }

    @ParameterizedTest
    @ValueSource(booleans = [false, true])
    fun damagedBackupBlocksResetUntilRetry(damageAfterPublication: Boolean) {
        val catalog = install()
        Files.write(history, unsupported)
        val warnings = mutableListOf<LogRecord>()
        val logger =
            object : Logger(null, null) {
                override fun log(record: LogRecord) {
                    warnings += record
                }
            }

        val damage = if (damageAfterPublication) ::damagePublishedBackup else ::damageStagedBackup
        val running = service(logger, publishBackup = damage)
        LocaleStartupCompletion(running, logger).onStarted()

        val failure = warnings.single().thrown
        assertArrayEquals(unsupported, Files.readAllBytes(history))
        val remaining = backups()
        assertEquals("Backup bytes differ from the original history", failure.cause?.message)
        assertTrue(failure.message.orEmpty().contains("Original history was not replaced"))

        if (damageAfterPublication) {
            val damaged = remaining.single()
            assertEquals("damaged", Files.readString(damaged))
            assertTrue(failure.message.orEmpty().contains("Unverified backup at $damaged"))
        } else {
            assertEquals(emptyList<Path>(), remaining)
            assertTrue(failure.message.orEmpty().contains("Cannot save backup"))
        }

        service(logger).recordStartedReference()
        val confirmed = (backups() - remaining.toSet()).single()
        assertFalse(Files.isSameFile(confirmed, history))
        assertArrayEquals(unsupported, Files.readAllBytes(confirmed))
        assertEquals(2, warnings.size)
        assertTrue(warnings.last().message.contains("Original saved to $confirmed"))
        assertEquals(LocaleMetadata(ReferenceSnapshot(english)), LocaleHistoryCodec.decode(Files.readAllBytes(history)))
        assertEquals("base.one=Hola\n", Files.readString(catalog))

        if (damageAfterPublication) {
            assertEquals("damaged", Files.readString(remaining.single()))
        }
    }

    private fun damagePublishedBackup(
        path: Path,
        bytes: ByteArray,
    ) {
        publishLocaleBackup(path, bytes)
        assertFalse(Files.isSameFile(path, history))
        Files.writeString(path, "damaged")
    }

    private fun damageStagedBackup(
        path: Path,
        bytes: ByteArray,
    ) {
        publishLocaleBackup(path, bytes) { staged ->
            Files.write(staged, bytes)
            Files.writeString(staged, "damaged")
        }
    }

    @Test
    fun interruptionAfterVerificationKeepsTheCopyAndRetryReadsTheLatestSource() {
        Files.write(history, unsupported)
        var interrupted = true
        val running =
            service { path, original, updated ->
                if (path == history && interrupted) {
                    throw IOException("Interrupted")
                }

                publishLocaleFile(path, original, updated)
            }
        val failure = assertThrows(IOException::class.java) { running.recordStartedReference() }
        val backup = backups().single()
        assertTrue(failure.message.orEmpty().contains(backup.toString()))
        assertArrayEquals(unsupported, Files.readAllBytes(history))
        assertArrayEquals(unsupported, Files.readAllBytes(backup))

        interrupted = false
        Files.writeString(history, "version=3")
        running.recordStartedReference()
        assertEquals("version=3", Files.readString(backups().single { it != backup }))
        assertArrayEquals(unsupported, Files.readAllBytes(backup))
        assertEquals(LocaleMetadata(ReferenceSnapshot(english)), LocaleHistoryCodec.decode(Files.readAllBytes(history)))
    }

    @Test
    fun externalReplacementDuringFreshPublicationWins() {
        val older = requireNotNull(javaClass.getResource("/history/v1.properties")).readBytes()
        Files.write(history, unsupported)
        val running =
            service { path, original, updated ->
                publishLocaleFile(path, original) { staged ->
                    Files.write(staged, updated)
                    if (path == history) {
                        Files.write(history, older)
                    }
                }
            }
        assertThrows(IOException::class.java) { running.recordStartedReference() }
        assertArrayEquals(unsupported, Files.readAllBytes(backups().single()))
        assertArrayEquals(older, Files.readAllBytes(history))
    }

    @Test
    fun restoringKnownGoodV1RecoversPendingReviewsAndExplicitApprovals() {
        val older = requireNotNull(javaClass.getResource("/history/v1.properties")).readBytes()
        Files.write(history, older)
        val catalog = install()
        Files.writeString(catalog, "base.one=Hola\nbase.two=Mundo\n")
        val reopened = service()
        val report = reportLines(reopened.check("es"))
        assertEquals("World", report.single { it.key == "review" }.arguments["old"])
        assertEquals("1", reportLines(reopened.approve("es", key)).last().arguments["count"])
        val approved = Files.copy(history, root.resolve("known-good.properties"))
        Files.write(history, unsupported)
        reopened.recordStartedReference()
        assertTrue(reportLines(reopened.check("es")).any { it.key == "history-gap" })
        Files.copy(approved, history, REPLACE_EXISTING)
        val restored = service()
        assertEquals("World", reportLines(restored.check("es")).single { it.key == "review" }.arguments["old"])
        assertEquals("0", reportLines(restored.approve("es", key)).last().arguments["count"])
    }

    @Test
    @EnabledOnOs(OS.LINUX)
    fun symbolicHistoryIsNeverFollowedOrReplaced() {
        val target = Files.write(root.resolve("outside"), unsupported)
        Files.createSymbolicLink(history, target)
        assertThrows(IOException::class.java) { service().recordStartedReference() }
        assertTrue(Files.isSymbolicLink(history))
        assertArrayEquals(unsupported, Files.readAllBytes(target))
        assertTrue(backups().isEmpty())
    }
}

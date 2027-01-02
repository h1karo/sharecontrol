// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.messages.maintenance

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import ru.h1karo.sharecontrol.messages.ReferenceTemplate
import ru.h1karo.sharecontrol.messages.argumentNames
import ru.h1karo.sharecontrol.messages.history.LocaleMetadataStore
import ru.h1karo.sharecontrol.messages.maintenance.report.LocaleReportLine
import ru.h1karo.sharecontrol.messages.maintenance.report.lines
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.util.logging.Logger

internal class LocaleApprovalWriteFailureTest {
    @TempDir
    lateinit var root: Path

    @Test
    fun allScopeReportsCatalogFindingsAndPendingEntriesWhenApprovalWriteFails() {
        val result = approveWithFailedHistoryWrite(LocaleApprovalScope.All)

        assertTrue(result.containsLine("invalid-entry", "base.invalid"))
        assertTrue(result.containsLine("invalid-entry", "updates.invalid"))
        assertTrue(result.containsLine("unknown", "base.unknown"))
        assertTrue(result.containsLine("unknown", "updates.unknown"))
        assertTrue(result.containsLine("file-error"))
        assertSummary(result, approved = "0", diagnostics = "4", awaiting = "2")
    }

    @Test
    fun domainScopeReportsOnlyItsFindingsAndPendingEntriesWhenApprovalWriteFails() {
        val result = approveWithFailedHistoryWrite(LocaleApprovalScope.Domain("base"))

        assertTrue(result.containsLine("invalid-entry", "base.invalid"))
        assertTrue(result.containsLine("unknown", "base.unknown"))
        assertTrue(result.none { it.arguments["key"] == "updates.invalid" })
        assertTrue(result.none { it.arguments["key"] == "updates.unknown" })
        assertTrue(result.containsLine("file-error"))
        assertSummary(result, approved = "0", diagnostics = "2", awaiting = "1")
    }

    @Test
    fun allScopeReportsCatalogFindingsAndPendingEntriesWhenHistoryCannotBeRead() {
        val result = approveWithUnreadableHistory(LocaleApprovalScope.All)

        assertTrue(result.containsLine("invalid-entry", "base.invalid"))
        assertTrue(result.containsLine("invalid-entry", "updates.invalid"))
        assertTrue(result.containsLine("unknown", "base.unknown"))
        assertTrue(result.containsLine("unknown", "updates.unknown"))
        assertTrue(result.containsLine("file-error"))
        assertSummary(result, approved = "0", diagnostics = "4", awaiting = "2")
    }

    @Test
    fun domainScopeReportsOnlyItsFindingsAndPendingEntriesWhenHistoryCannotBeRead() {
        val result = approveWithUnreadableHistory(LocaleApprovalScope.Domain("base"))

        assertTrue(result.containsLine("invalid-entry", "base.invalid"))
        assertTrue(result.containsLine("unknown", "base.unknown"))
        assertTrue(result.none { it.arguments["key"] == "updates.invalid" })
        assertTrue(result.none { it.arguments["key"] == "updates.unknown" })
        assertTrue(result.containsLine("file-error"))
        assertSummary(result, approved = "0", diagnostics = "2", awaiting = "1")
    }

    private fun approveWithFailedHistoryWrite(scope: LocaleApprovalScope): List<LocaleReportLine> =
        approveWithHistory(scope) { root, currentReference ->
            val logger = Logger.getAnonymousLogger()
            val store =
                LocaleMetadataStore(root, logger) { _, _, _ ->
                    throw IOException("Simulated metadata publication failure")
                }
            LocaleMaintenance(root, currentReference, store, logger)
        }

    private fun approveWithUnreadableHistory(scope: LocaleApprovalScope): List<LocaleReportLine> =
        approveWithHistory(scope) { root, currentReference ->
            val history = root.resolve("locale-history.properties")
            Files.delete(history)
            Files.createDirectory(history)
            LocaleMaintenance(root, currentReference, Logger.getAnonymousLogger())
        }

    private fun approveWithHistory(
        scope: LocaleApprovalScope,
        createService: (Path, Map<String, ReferenceTemplate>) -> LocaleMaintenance,
    ): List<LocaleReportLine> {
        val currentReference = installPendingUpgrade()
        val history = root.resolve("locale-history.properties")
        val originalHistory = Files.readAllBytes(history)

        val failing = createService(root, currentReference)
        val failure = assertThrows(LocaleMaintenanceException::class.java) { failing.approve("es", scope) }
        assertEquals(history, failure.path)
        val result = failure.lines()
        assertEquals(listOf("file-error", "approved"), result.takeLast(2).map { it.key })

        if (Files.isRegularFile(history)) {
            assertEquals("Simulated metadata publication failure", failure.cause.message)
            assertArrayEquals(originalHistory, Files.readAllBytes(history))
        } else {
            assertTrue(Files.isDirectory(history))
        }

        return result
    }

    private fun installPendingUpgrade(): Map<String, ReferenceTemplate> {
        val oldEnglish =
            mapOf(
                "base.changed" to "Old base {name}",
                "base.invalid" to "Base expects {name}",
                "updates.changed" to "Old update {name}",
                "updates.invalid" to "Update expects {name}",
            )
        val oldReference = oldEnglish.toReferenceTemplates()
        LocaleMaintenance(root, oldReference, Logger.getAnonymousLogger()).recordStartedReference()

        val locales = Files.createDirectories(root.resolve("locales"))
        Files.writeString(
            locales.resolve("es.properties"),
            """
            base.changed=Traducción {name}
            base.invalid=Inválido {wrong}
            base.unknown=Desconocido
            updates.changed=Actualización {name}
            updates.invalid=Inválido {wrong}
            updates.unknown=Desconocido
            """.trimIndent() + "\n",
        )

        val currentEnglish =
            oldEnglish +
                mapOf(
                    "base.changed" to "New base {name}",
                    "updates.changed" to "New update {name}",
                    "base.pending" to "Pending base",
                    "updates.pending" to "Pending update",
                )
        val currentReference = currentEnglish.toReferenceTemplates()
        val current = LocaleMaintenance(root, currentReference, Logger.getAnonymousLogger())
        current.recordStartedReference()
        current.sync("es")
        return currentReference
    }

    private fun Map<String, String>.toReferenceTemplates(): Map<String, ReferenceTemplate> =
        mapValues { (_, text) -> ReferenceTemplate(text, argumentNames(text)) }

    private fun List<LocaleReportLine>.containsLine(
        key: String,
        entry: String? = null,
    ): Boolean = any { it.key == key && (entry == null || it.arguments["key"] == entry) }

    private fun assertSummary(
        result: List<LocaleReportLine>,
        approved: String,
        diagnostics: String,
        awaiting: String,
    ) {
        val summary = result.single { it.key == "approved" }
        assertEquals(approved, summary.arguments["count"])
        assertEquals(diagnostics, summary.arguments["diagnostics"])
        assertEquals(awaiting, summary.arguments["awaiting"])
    }
}

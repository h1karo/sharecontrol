// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.messages.maintenance

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import ru.h1karo.sharecontrol.messages.ReferenceTemplate
import ru.h1karo.sharecontrol.messages.argumentNames
import ru.h1karo.sharecontrol.messages.files.publishLocaleFile
import ru.h1karo.sharecontrol.messages.history.LocaleMetadataStore
import ru.h1karo.sharecontrol.messages.maintenance.report.LocaleReportLine
import ru.h1karo.sharecontrol.messages.maintenance.report.lines
import ru.h1karo.sharecontrol.messages.maintenance.report.reportLines
import java.io.IOException
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.logging.Logger

internal class LocaleMaintenanceTest {
    @TempDir
    lateinit var root: Path

    @Test
    fun syncPreservesPhysicalEntriesAndTracksStubsAcrossReferenceChanges() {
        val first = start("base.old" to "Old", "base.present" to "English")
        val savedLines = listOf("# owner", "base.present=Español", """retired.x=uno\""", "  dos")
        val spanish = install("es", savedLines.joinToString("\r\n"))
        assertTrue(reportLines(first.check("es")).containsLine("history-gap"))

        val next = start("base.old" to "Old", "base.present" to "English", "new-domain.added" to "New {name}")
        val before = Files.readAllBytes(spanish)
        val missing = reportLines(next.check("es"))
        assertTrue(missing.containsLine("missing", "base.old"))
        assertTrue(missing.containsLine("new-missing", "new-domain.added"))
        assertArrayEquals(before, Files.readAllBytes(spanish))

        val synced = reportLines(next.sync("es")).single()
        assertEquals("2", synced.arguments["added"])
        assertEquals("1", synced.arguments["annotated"])
        val after = Files.readAllBytes(spanish)
        val rendered = Files.readString(spanish)
        val annotatedPrefix = savedLines.take(2) + "# [ShareControl:unknown]"
        assertTrue(rendered.startsWith(annotatedPrefix.joinToString("\r\n")))
        assertTrue(rendered.contains(savedLines.drop(2).joinToString("\r\n", postfix = "\r\n")))
        assertTrue(reportLines(next.check("es")).containsLine("awaiting", "new-domain.added"))
        assertEquals("0", reportLines(next.sync("es")).single().arguments["added"])
        assertArrayEquals(after, Files.readAllBytes(spanish))

        val upgraded = start("base.old" to "Old", "base.present" to "English", "new-domain.added" to "Changed {who}")
        assertTrue(reportLines(upgraded.check("es")).containsLine("awaiting-changed", "new-domain.added"))
        assertTrue(reportLines(upgraded.check("es")).containsLine("invalid-entry", "new-domain.added"))
        assertEquals("0", reportLines(upgraded.approve("es", LocaleApprovalScope.All)).last().arguments["count"])
        assertArrayEquals(after, Files.readAllBytes(spanish))
        Files.writeString(spanish, rendered.replace("New {name}", "Traducido {who}"))
        assertFalse(reportLines(upgraded.check("es")).containsLine("awaiting-changed", "new-domain.added"))
        assertTrue(reportLines(upgraded.check("es")).containsLine("review", "new-domain.added"))
    }

    @Test
    fun approvalPersistsByScopeAndLocalContentAcrossRestartAndUnrelatedUpgrade() {
        val initial = mapOf("base.usage" to "Base old", "updates.usage" to "Updates old", "rules.message" to "Rule")
        start(*initial.toList().toTypedArray())
        val spanish =
            install(
                "es",
                """
                base.usage=Base español
                updates.usage=Actualización
                rules.message=Bad {name}
                old.typo=Unknown
                """.trimIndent(),
            )
        install("es-MX", "base.usage=Base regional\nupdates.usage=Actualización regional\n")

        val updated = initial + mapOf("base.usage" to "Base changed", "updates.usage" to "Updates changed")
        val service = start(*updated.toList().toTypedArray())
        assertTrue(reportLines(service.check("es")).containsLine("review", "updates.usage"))
        val before = Files.readAllBytes(spanish)

        val scoped = reportLines(service.approve("es", LocaleApprovalScope.Domain("updates"))).last()
        assertEquals("1", scoped.arguments["count"])
        assertFalse(reportLines(service.check("es")).containsLine("review", "updates.usage"))
        assertTrue(reportLines(service.check("es")).containsLine("review", "base.usage"))
        assertTrue(reportLines(service.check("es-mx")).containsLine("review", "updates.usage"))
        assertTrue(reportLines(service.check("es")).containsLine("invalid-entry", "rules.message"))

        assertEquals("1", reportLines(service.approve("es", LocaleApprovalScope.All)).last().arguments["count"])
        assertEquals("0", reportLines(service.approve("es", LocaleApprovalScope.All)).last().arguments["count"])
        assertArrayEquals(before, Files.readAllBytes(spanish))

        val history = root.resolve("locale-history.properties")
        val approved = Files.readAllBytes(history)
        val fingerprint = "e9952f962d9ab2533a2ce311a78d6166d0252df11ac149e5e40cf3d41124d066"
        assertTrue("approval.es.updates.usage=$fingerprint" in Files.readAllLines(history))
        start(*updated.toList().toTypedArray())
        assertArrayEquals(approved, Files.readAllBytes(history))

        val unrelatedUpgrade = updated + ("rules.message" to "New Rule")
        val restarted = start(*unrelatedUpgrade.toList().toTypedArray())
        assertFalse(reportLines(restarted.check("es")).containsLine("review", "updates.usage"))
        assertTrue(reportLines(restarted.check("es-MX")).containsLine("review", "updates.usage"))

        Files.writeString(spanish, Files.readString(spanish).replace("Actualización", "Actualizaciones"))
        assertTrue(reportLines(restarted.check("es")).containsLine("review", "updates.usage"))
    }

    @Test
    fun checkAndApproveUseReadableHistoryAfterStartupCouldNotRecordTheNewReference() {
        start("base.one" to "Earlier one", "base.two" to "Earlier two", "base.retired" to "Retired")
        val spanish = install("es", listOf("base.one=Uno", "base.two=Dos", "base.retired=Anterior").joinToString("\n"))
        val current =
            mapOf(
                "base.one" to ReferenceTemplate("New one", emptySet()),
                "base.two" to ReferenceTemplate("New two", emptySet()),
                "base.added" to ReferenceTemplate("Added", emptySet()),
            )
        val logger = Logger.getAnonymousLogger()
        var available = false
        val store =
            LocaleMetadataStore(root, logger) { path, original, updated ->
                if (!available) {
                    throw IOException("Disk full")
                }

                publishLocaleFile(path, original, updated)
            }
        val running = LocaleMaintenance(root, current, store, logger)

        val history = root.resolve("locale-history.properties")
        val originalHistory = Files.readAllBytes(history)
        val originalCatalog = Files.readAllBytes(spanish)
        assertThrows(IOException::class.java) { running.recordStartedReference() }
        available = true
        val before = reportLines(running.check("es"))
        assertFalse(before.containsLine("history-gap"))
        val review = before.single { it.key == "review" && it.arguments["key"] == "base.one" }
        assertEquals("Earlier one", review.arguments["old"])
        assertEquals("New one", review.arguments["new"])
        assertTrue(before.containsLine("removed", "base.retired"))
        assertTrue(before.containsLine("new-missing", "base.added"))
        assertArrayEquals(originalHistory, Files.readAllBytes(history))
        assertArrayEquals(originalCatalog, Files.readAllBytes(spanish))

        assertEquals(
            "1",
            reportLines(running.approve("es", LocaleApprovalScope.Key("base.one"))).last().arguments["count"],
        )
        val check = reportLines(running.check("es"))
        assertFalse(check.containsLine("review", "base.one"))
        assertTrue(check.containsLine("review", "base.two"))
        assertTrue(check.containsLine("removed", "base.retired"))
        assertTrue(check.containsLine("new-missing", "base.added"))
    }

    @Test
    fun editingExplicitlyApprovedValueReopensReviewEvenWithUnchangedEnglish() {
        val initial = start("base.one" to "First", "commands.two" to "Second")
        val spanish = install("es", "base.one=Uno\ncommands.two=Dos\n")
        install("es-MX", "base.one=Otro\ncommands.two=Segundo\n")
        assertEquals(
            "1",
            reportLines(initial.approve("es", LocaleApprovalScope.Key("base.one"))).last().arguments["count"],
        )
        assertEquals(
            "1",
            reportLines(initial.approve("es", LocaleApprovalScope.Key("commands.two"))).last().arguments["count"],
        )
        assertEquals(
            "1",
            reportLines(initial.approve("es-MX", LocaleApprovalScope.Key("base.one"))).last().arguments["count"],
        )

        val equivalent = listOf("# comment", """base.one=U\u006eo""", "commands.two=Dos")
        Files.writeString(spanish, equivalent.joinToString("\n"))
        val restarted = start("base.one" to "First", "commands.two" to "Second")
        assertFalse(reportLines(restarted.check("es")).containsLine("local-review", "base.one"))

        Files.writeString(spanish, "base.one=Primero\ncommands.two=Segundo\n")
        install("es-MX", "base.one=Región\ncommands.two=Segundo\n")
        val check = reportLines(restarted.check("es"))
        val review = check.single { it.key == "local-review" && it.arguments["key"] == "base.one" }
        assertEquals("First", review.arguments["english"])
        assertEquals("Primero", review.arguments["value"])
        assertEquals("/sc locale approve es base.one", review.arguments["command"])
        assertTrue(check.containsLine("local-review", "commands.two"))
        assertFalse(check.containsLine("review", "base.one"))

        val scoped = reportLines(restarted.approve("es", LocaleApprovalScope.Domain("base"))).last()
        assertEquals("1", scoped.arguments["count"])
        assertFalse(reportLines(restarted.check("es")).containsLine("local-review", "base.one"))
        assertTrue(reportLines(restarted.check("es")).containsLine("local-review", "commands.two"))
        assertEquals("1", reportLines(restarted.approve("es", LocaleApprovalScope.All)).last().arguments["count"])
        assertEquals("0", reportLines(restarted.approve("es", LocaleApprovalScope.All)).last().arguments["count"])
        assertTrue(reportLines(restarted.check("es-MX")).containsLine("local-review", "base.one"))
        assertFalse(reportLines(restarted.check("es")).containsLine("local-review", "commands.two"))
    }

    @Test
    fun removedStubStopsCountingAsPendingUntilItsKeyReturns() {
        val initial = start("base.removed" to "Removed", "base.keep" to "Keep")
        val spanish = install("es", "base.keep=Conservar\n")
        assertEquals("1", reportLines(initial.sync("es")).single().arguments["added"])
        assertTrue(reportLines(initial.check("es")).containsLine("awaiting", "base.removed"))

        val removal = start("base.keep" to "Keep")
        assertEquals("1", reportLines(removal.sync("es")).single().arguments["annotated"])
        val removed = reportLines(removal.check("es"))
        assertTrue(removed.containsLine("removed", "base.removed"))
        assertFalse(removed.containsLine("awaiting", "base.removed"))
        assertEquals(
            "0",
            reportLines(removal.approve("es", LocaleApprovalScope.Domain("base"))).last().arguments["awaiting"],
        )
        assertEquals("0", reportLines(removal.approve("es", LocaleApprovalScope.All)).last().arguments["awaiting"])
        assertTrue(Files.readString(spanish).contains("[ShareControl:todo "))

        val restored = start("base.removed" to "Removed", "base.keep" to "Keep")
        assertTrue(reportLines(restored.check("es")).containsLine("awaiting", "base.removed"))
        assertEquals("1", reportLines(restored.sync("es")).single().arguments["cleared"])
        assertTrue(reportLines(restored.check("es")).containsLine("awaiting", "base.removed"))
    }

    @Test
    fun recordsRemovalAndRestorationWithoutTouchingContinuedTranslation() {
        start("base.removed" to "Removal English", "base.keep" to "Keep")
        val ownerSource =
            """
            # owner
            base.removed=Continuado\
              texto
            base.keep=Keep
            """.trimIndent() + "\n"
        val spanish = install("es", ownerSource)
        val removal = start("base.keep" to "Keep")
        val report = reportLines(removal.check("es")).single { it.key == "removed" }
        assertEquals("Removal English", report.arguments["english"])

        assertEquals("1", reportLines(removal.sync("es")).single().arguments["annotated"])
        assertEquals("0", reportLines(removal.sync("es")).single().arguments["annotated"])
        val annotated = Files.readString(spanish)
        assertTrue(annotated.startsWith("# owner\n# [ShareControl:unknown]"))
        assertTrue(annotated.endsWith(ownerSource.substringAfter('\n')))

        val restored = start("base.removed" to "Removal English", "base.keep" to "Keep")
        assertTrue(reportLines(restored.check("es")).containsLine("review", "base.removed"))
        assertEquals("1", reportLines(restored.sync("es")).single().arguments["cleared"])
        assertEquals(ownerSource, Files.readString(spanish))
    }

    @Test
    fun whollyUnreadableCatalogSkipsPublishing() {
        val service = start("base.required" to "Required")
        val spanish = install("es", "base.ok=first")
        val invalid = byteArrayOf(0xff.toByte())
        Files.write(spanish, invalid)
        val check = assertThrows(LocaleMaintenanceException::class.java) { service.check("es") }
        val sync = assertThrows(LocaleMaintenanceException::class.java) { service.sync("es") }
        val approval =
            assertThrows(LocaleMaintenanceException::class.java) { service.approve("es", LocaleApprovalScope.All) }
        assertEquals("file-error", check.lines().single().key)
        assertEquals("file-error", sync.lines().single().key)
        assertEquals("0", approval.lines().last().arguments["count"])
        assertArrayEquals(invalid, Files.readAllBytes(spanish))
    }

    @Test
    fun createsTranslationFromJarAndAcceptsDeliberatelyIdenticalWording() {
        val service = start("base.usage" to "Packaged usage")
        val english = install("en", "base.usage=Edited by owner\n")
        val oldEnglish = Files.readAllBytes(english)

        val missing = assertThrows(LocaleMaintenanceException::class.java) { service.check("es") }
        assertTrue(missing.lines().containsLine("missing-file"))
        assertEquals("1", reportLines(service.sync("es")).single().arguments["added"])
        val pending = reportLines(service.check("es")).single { it.key == "awaiting" }
        assertEquals("Packaged usage", pending.arguments["value"])
        val pendingApproval = reportLines(service.approve("es", LocaleApprovalScope.Key("base.usage")))
        assertTrue(pendingApproval.containsLine("cannot-approve-todo", "base.usage"))
        assertEquals("0", pendingApproval.last().arguments["count"])

        install("es", "base.usage=Packaged usage\n")
        assertFalse(reportLines(service.check("es")).containsLine("awaiting", "base.usage"))
        assertEquals(
            "1",
            reportLines(service.approve("es", LocaleApprovalScope.Key("base.usage"))).last().arguments["count"],
        )
        assertArrayEquals(oldEnglish, Files.readAllBytes(english))
    }

    @Test
    fun publisherPreservesOwnerEditOrCreationSinceRead() {
        val spanish = install("es", "base.usage=original\n")
        val original = Files.readAllBytes(spanish)
        val edited = "base.usage=owner edit\n"
        Files.writeString(spanish, edited)
        assertThrows(IOException::class.java) {
            publishLocaleFile(spanish, original, "base.usage=another value\n")
        }
        assertThrows(IOException::class.java) {
            publishLocaleFile(spanish, null, "base.usage=another value\n")
        }
        assertEquals(edited, Files.readString(spanish))
    }

    @Test
    fun ownerCommentsKeepUntranslatedStubsPendingForEveryApprovalScope() {
        val first = start("base.help" to "Help")
        first.sync("es")
        val path = root.resolve("locales/es.properties")
        val source = Files.readString(path).replace("base.help=", "# note\n  ! translator\nbase.help=")
        Files.writeString(path, source)

        val service = start("base.help" to "New help")
        val scopes =
            listOf(LocaleApprovalScope.Key("base.help"), LocaleApprovalScope.Domain("base"), LocaleApprovalScope.All)
        for (scope in scopes) {
            assertTrue(reportLines(service.check("es")).containsLine("awaiting-changed", "base.help"))
            val summary = reportLines(service.approve("es", scope)).last()
            assertEquals("0", summary.arguments["count"])
            assertEquals("1", summary.arguments["awaiting"])
        }

        assertEquals(source, Files.readString(path))
        Files.writeString(path, source.substringAfter('\n'))
        assertEquals("1", reportLines(service.approve("es", LocaleApprovalScope.All)).last().arguments["count"])
    }

    @Test
    fun blankLinesPreservePendingStubsWithoutCrossingAnotherProperty() {
        val first = start("base.help" to "Help")
        first.sync("es")
        val path = root.resolve("locales/es.properties")
        val stub = Files.readString(path)
        val gap = listOf("", " \t\u000c", "# note", "").joinToString("\r\n")
        val spaced = stub.replace("base.help=", gap + "base.help=")
        Files.writeString(path, spaced)
        assertTrue(reportLines(first.check("es")).containsLine("awaiting", "base.help"))
        val single = reportLines(first.approve("es", LocaleApprovalScope.Key("base.help")))
        assertTrue(single.containsLine("cannot-approve-todo", "base.help"))

        val next = start("base.help" to "New help")
        assertTrue(reportLines(next.check("es")).containsLine("awaiting-changed", "base.help"))
        val summary = reportLines(next.approve("es", LocaleApprovalScope.All)).last()
        assertEquals("0", summary.arguments["count"])
        assertEquals("1", summary.arguments["awaiting"])
        assertEquals(spaced, Files.readString(path))

        Files.writeString(path, spaced.replace("base.help=", "base.other=Other\nbase.help="))
        assertFalse(reportLines(next.check("es")).containsLine("awaiting-changed", "base.help"))
    }

    @Test
    fun domainApprovalExcludesBareKeysButKeepsUnknownNestedKeys() {
        val service = start("updates.usage" to "Usage")
        val entries = listOf("updates.usage=Uso", "updates=typo", "updates.old.key=Retired")
        install("es", entries.joinToString("\n"))
        assertTrue(reportLines(service.check("es")).containsLine("unknown", "updates"))

        val domain = reportLines(service.approve("es", LocaleApprovalScope.Domain("updates")))
        assertFalse(domain.containsLine("unknown", "updates"))
        assertTrue(domain.containsLine("unknown", "updates.old.key"))
        val nested = reportLines(service.approve("es", LocaleApprovalScope.Domain("updates.old")))
        assertEquals("0", nested.last().arguments["diagnostics"])
        assertEquals("1", domain.last().arguments["diagnostics"])

        val all = reportLines(service.approve("es", LocaleApprovalScope.All))
        assertTrue(all.containsLine("unknown", "updates"))
        assertEquals("2", all.last().arguments["diagnostics"])
    }

    @Test
    fun failedLocaleDiscoveryReportsTheRequestedApprovalScope() {
        val service = start("base.usage" to "Usage")
        val history = root.resolve("locale-history.properties")
        val before = Files.readAllBytes(history)
        val blocked = Files.writeString(root.resolve("locales"), "owner data")

        val scopes = mapOf(LocaleApprovalScope.All to "--all", LocaleApprovalScope.Domain("base") to "--domain base")
        for ((scope, name) in scopes) {
            val result = assertThrows(LocaleMaintenanceException::class.java) { service.approve("es", scope) }.lines()
            assertEquals(listOf("file-error", "approved"), result.map { it.key })
            val summary = result.last().arguments
            assertEquals(name, summary["scope"])
            assertEquals("0", summary["count"])
            assertEquals("1", summary["diagnostics"])
            assertEquals("/sc locale check es", summary["command"])
        }

        assertEquals("owner data", Files.readString(blocked))
        assertArrayEquals(before, Files.readAllBytes(history))
    }

    @Test
    fun readableInvalidTranslationRemainsReviewableButCannotBeApproved() {
        start("base.changed" to "Before")
        install("es", "base.changed=Hola {wrong}")
        val current = start("base.changed" to "After {user}")

        val lines = reportLines(current.check("es"))
        assertEquals(listOf("invalid-entry", "review"), lines.map { it.key })
        assertEquals("Hola {wrong}", lines.last().arguments["value"])
        val approval = reportLines(current.approve("es", LocaleApprovalScope.Key("base.changed")))
        assertEquals("0", approval.last().arguments["count"])
        assertEquals(lines, reportLines(current.check("es")))
    }

    @Test
    fun startedReferenceRetainsTemplatesFromConstruction() {
        val original = ReferenceTemplate("Original", emptySet())
        val templates = mutableMapOf("base.key" to original)
        val maintenance = LocaleMaintenance(root, templates, Logger.getAnonymousLogger())
        templates.clear()
        maintenance.recordStartedReference()
        install("es", "base.key=Hola")

        val updated = start("base.key" to "Changed")
        assertEquals("Original", reportLines(updated.check("es")).single().arguments["old"])
    }

    @Test
    fun failedSyncPublicationPreservesTheCauseAndLeavesTheCatalogAbsent() {
        FileSystems.newFileSystem(root.resolve("locales.zip"), mapOf("create" to "true")).use { zip ->
            val directory = zip.getPath("/ShareControl")
            Files.createDirectories(directory.resolve("locales"))
            val english = mapOf("base.one" to ReferenceTemplate("Hello", emptySet()))
            val running = LocaleMaintenance(directory, english, Logger.getAnonymousLogger())
            val failure = assertThrows(LocaleMaintenanceException::class.java) { running.sync("es") }

            val path = directory.resolve("locales/es.properties")
            assertEquals(path, failure.path)
            assertTrue(failure.cause.cause is UnsupportedOperationException)
            assertTrue(Files.notExists(path))
            val line = failure.lines().single()
            assertEquals("file-error", line.key)
            assertEquals(path.toString(), line.arguments["path"])
            assertEquals(failure.cause.message, line.arguments["reason"])
        }
    }

    @Test
    fun checkDuringApprovalSeesThePublishedHistory() {
        start("base.one" to "Earlier")
        install("es", "base.one=Hola")
        val english = mapOf("base.one" to ReferenceTemplate("Revised", emptySet()))
        val logger = Logger.getAnonymousLogger()
        val writing = CountDownLatch(1)
        val release = CountDownLatch(1)
        val store =
            LocaleMetadataStore(root, logger) { path, original, updated ->
                writing.countDown()
                check(release.await(30, TimeUnit.SECONDS))
                publishLocaleFile(path, original, updated)
            }
        val running = LocaleMaintenance(root, english, store, logger)
        assertTrue(reportLines(running.check("es")).containsLine("review", "base.one"))

        val reading = CountDownLatch(1)
        val workers = Executors.newVirtualThreadPerTaskExecutor()
        try {
            val approval = workers.submit<LocaleResult> { running.approve("es", LocaleApprovalScope.All) }
            assertTrue(writing.await(10, TimeUnit.SECONDS))

            val result =
                workers.submit<LocaleResult> {
                    reading.countDown()
                    running.check("es")
                }
            assertTrue(reading.await(10, TimeUnit.SECONDS))
            assertThrows(TimeoutException::class.java) { result.get(1, TimeUnit.SECONDS) }

            release.countDown()
            assertEquals("1", reportLines(approval.get(10, TimeUnit.SECONDS)).last().arguments["count"])
            assertEquals("current", reportLines(result.get(10, TimeUnit.SECONDS)).single().key)
        } finally {
            release.countDown()
            workers.shutdownNow()
            assertTrue(workers.awaitTermination(10, TimeUnit.SECONDS))
        }
    }

    private fun start(vararg references: Pair<String, String>): LocaleMaintenance {
        val templates = references.toMap().mapValues { (_, text) -> ReferenceTemplate(text, argumentNames(text)) }
        val maintenance = LocaleMaintenance(root, templates, Logger.getAnonymousLogger())
        maintenance.recordStartedReference()
        return maintenance
    }

    private fun install(
        tag: String,
        source: String,
    ): Path {
        val directory = Files.createDirectories(root.resolve("locales"))
        return Files.writeString(directory.resolve("$tag.properties"), source)
    }

    private fun List<LocaleReportLine>.containsLine(
        key: String,
        entry: String? = null,
    ): Boolean = any { it.key == key && it.arguments["key"] == entry }
}

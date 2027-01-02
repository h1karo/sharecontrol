// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.messages.catalog.properties

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import ru.h1karo.sharecontrol.messages.CatalogDiagnostic
import ru.h1karo.sharecontrol.messages.LocaleSettings
import ru.h1karo.sharecontrol.messages.Message
import ru.h1karo.sharecontrol.messages.MessageDomain
import ru.h1karo.sharecontrol.messages.ReferenceTemplate
import ru.h1karo.sharecontrol.messages.catalog.MessageCatalogStore
import ru.h1karo.sharecontrol.messages.maintenance.LocaleApprovalScope
import ru.h1karo.sharecontrol.messages.maintenance.LocaleMaintenance
import ru.h1karo.sharecontrol.messages.maintenance.LocaleMaintenanceException
import ru.h1karo.sharecontrol.messages.maintenance.report.lines
import ru.h1karo.sharecontrol.messages.maintenance.report.reportLines
import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale
import java.util.logging.Logger

internal class InstalledCatalogEncodingTest {
    @TempDir
    lateinit var root: Path

    @Test
    fun rendersReadableSiblingsAndReportsOnlyTheMalformedEntry() {
        val keys =
            mapOf(
                "coded" to setOf("user"),
                "denied" to emptySet(),
                "usage" to emptySet(),
                "version" to emptySet(),
            )
        val store = MessageCatalogStore(setOf(MessageDomain("installed", javaClass, keys)))
        store.installAndLoad(root, LocaleSettings())
        val locales = root.resolve("locales")
        val english = locales.resolve("en.properties")
        Files.writeString(english, Files.readString(english).replace("Packaged version", "Owner English"))
        val spanish = locales.resolve("es.properties")
        val bytes = writeMixedCatalog(spanish) + "installed.coded=Usuario {user}\r\n".toByteArray()
        Files.write(spanish, bytes)

        val snapshot = store.loadInstalled(root, LocaleSettings())
        val locale = Locale.forLanguageTag("es")

        assertEquals("Sintaxis", snapshot.template(Message("installed", "usage"), locale))
        assertEquals("Denegado \uFFFD", snapshot.template(Message("installed", "denied"), locale))
        assertEquals("Packaged version", snapshot.template(Message("installed", "version"), locale))
        assertEquals(
            listOf(CatalogDiagnostic("es", spanish, "installed.version", "Malformed UTF-8")),
            snapshot.diagnostics.filter { it.path == spanish },
        )
        assertArrayEquals(bytes, Files.readAllBytes(spanish))
    }

    @Test
    fun checksApprovesAndSyncsRecoverableEntriesWithoutReencodingOwnerBytes() {
        val spanish = Files.createDirectory(root.resolve("locales")).resolve("es.properties")
        val original = writeMixedCatalog(spanish)
        val reference =
            mapOf(
                "installed.usage" to ReferenceTemplate("Usage", emptySet()),
                "installed.version" to ReferenceTemplate("Version", emptySet()),
                "installed.denied" to ReferenceTemplate("Denied", emptySet()),
                "installed.new" to ReferenceTemplate("Español de prueba", emptySet()),
            )
        val maintenance = LocaleMaintenance(root, reference, Logger.getAnonymousLogger())
        maintenance.recordStartedReference()

        val check = reportLines(maintenance.check("es"))
        val invalid = check.single { it.key == "invalid-entry" }
        assertEquals("installed.version", invalid.arguments["key"])
        assertEquals("Malformed UTF-8", invalid.arguments["reason"])
        assertFalse(check.any { it.key == "file-error" })
        val invalidApproval = reportLines(maintenance.approve("es", LocaleApprovalScope.Key("installed.version")))
        val validApproval = reportLines(maintenance.approve("es", LocaleApprovalScope.Key("installed.usage")))
        assertEquals("0", invalidApproval.last().arguments["count"])
        assertEquals("1", validApproval.last().arguments["count"])
        assertArrayEquals(original, Files.readAllBytes(spanish))

        assertEquals("1", reportLines(maintenance.sync("es")).single().arguments["added"])
        val synced = Files.readAllBytes(spanish)
        assertArrayEquals(original, synced.copyOf(original.size))
        val added = readInstalledCatalog(spanish).entries.single { it.key == "installed.new" }
        assertEquals("Español de prueba", added.value)
        assertEquals("0", reportLines(maintenance.sync("es")).single().arguments["added"])
        assertArrayEquals(synced, Files.readAllBytes(spanish))
    }

    @Test
    fun skipsSyncWhenMalformedBytesObscureAPropertyKey() {
        val spanish = Files.createDirectory(root.resolve("locales")).resolve("es.properties")
        val bytes = "installed.usage=Sintaxis\ninstalled.".toByteArray() + INVALID_UTF8 + "=Indeterminado".toByteArray()
        Files.write(spanish, bytes)
        val reference =
            mapOf(
                "installed.usage" to ReferenceTemplate("Usage", emptySet()),
                "installed.version" to ReferenceTemplate("Version", emptySet()),
            )
        val maintenance = LocaleMaintenance(root, reference, Logger.getAnonymousLogger())

        val check = reportLines(maintenance.check("es"))
        assertTrue(check.any { it.key == "invalid-entry" && it.arguments["reason"] == "Malformed UTF-8" })
        val failure = assertThrows(LocaleMaintenanceException::class.java) { maintenance.sync("es") }
        assertEquals("The file contains an unreadable property key", failure.cause.message)
        assertEquals("file-error", failure.lines().single().key)
        assertArrayEquals(bytes, Files.readAllBytes(spanish))
    }

    private fun writeMixedCatalog(path: Path): ByteArray {
        val firstLines = "# Traducción del propietario\r\ninstalled.usage=Sintaxis\r\n"
        val invalidEntryPrefix = """installed.vers\u0069on=Prefijo\""" + "\r\n  dañ"
        val lastLine = "\r\ninstalled.denied=Denegado \uFFFD\r\n"
        val bytes = (firstLines + invalidEntryPrefix).toByteArray() + INVALID_UTF8 + lastLine.toByteArray()
        Files.write(path, bytes)
        return bytes
    }

    private companion object {
        val INVALID_UTF8 = byteArrayOf(0xff.toByte())
    }
}

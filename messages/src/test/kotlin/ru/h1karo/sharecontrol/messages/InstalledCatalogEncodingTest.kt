// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.messages

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale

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
        store.loadInstalled(root, LocaleSettings(), exportShipped = true)
        val locales = root.resolve("locales")
        val english = locales.resolve("en.properties")
        Files.writeString(english, Files.readString(english).replace("Packaged version", "Owner English"))
        val spanish = locales.resolve("es.properties")
        val bytes = writeMixedCatalog(spanish) + "installed.coded=Usuario {user}\r\n".toByteArray()
        Files.write(spanish, bytes)

        val snapshot = store.loadInstalled(root, LocaleSettings(), exportShipped = false)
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

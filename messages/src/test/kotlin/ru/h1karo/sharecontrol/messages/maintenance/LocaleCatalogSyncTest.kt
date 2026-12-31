// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.messages.maintenance

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import ru.h1karo.sharecontrol.messages.ReferenceTemplate
import ru.h1karo.sharecontrol.messages.catalog.properties.parseInstalledCatalog
import ru.h1karo.sharecontrol.messages.catalog.properties.readInstalledCatalog
import ru.h1karo.sharecontrol.messages.maintenance.LocaleCatalogSync.awaitingTranslations
import ru.h1karo.sharecontrol.messages.maintenance.LocaleCatalogSync.syncCatalog
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path

internal class LocaleCatalogSyncTest {
    @TempDir
    lateinit var temporaryDirectory: Path

    @Test
    fun appendsMissingKeyAfterValidContinuationAtEofWithOrWithoutFinalNewline() {
        for (ending in listOf("", "\n")) {
            val source = "known.translation=translated\\$ending"
            val document = parseInstalledCatalog(source)

            assertEquals("translated", document.entries.single().value)
            assertTrue(document.hasUnterminatedContinuation)

            val sync = syncCatalog(document, english, markStubs = true)
            val updated = document.reparse(sync.source)

            assertEquals("known.translation", updated.entries[0].key)
            assertEquals("translated", updated.entries[0].value)
            assertEquals("English new", updated.entries.single { it.key == "new.translation" }.value)
            assertEquals(mapOf("new.translation" to "English new"), updated.awaitingTranslations())
            assertTrue(sync.source.startsWith(source))

            val repeated = syncCatalog(updated, english, markStubs = true)
            assertEquals(sync.source, repeated.source)
            assertEquals(0, repeated.additions)
        }
    }

    @Test
    fun appendsTodoAfterMalformedContinuationWithoutChangingOriginalBytes() {
        for (ending in listOf("", "\n")) {
            val originalBytes =
                "known.translation=damaged ".toByteArray(StandardCharsets.UTF_8) +
                    byteArrayOf(0xff.toByte()) +
                    "\\$ending".toByteArray(StandardCharsets.UTF_8)
            val path = temporaryDirectory.resolve("catalog.properties")
            Files.write(path, originalBytes)

            val document = readInstalledCatalog(path)
            assertEquals("known.translation", document.entries.single().key)
            assertEquals("Malformed UTF-8", document.entries.single().problem)
            assertTrue(document.hasUnterminatedContinuation)

            val sync = syncCatalog(document, english, markStubs = true)
            val updated = document.reparse(sync.source)
            val updatedBytes = document.fileBytes(sync.source)

            assertArrayEquals(originalBytes, updatedBytes.copyOfRange(0, originalBytes.size))
            assertEquals("Malformed UTF-8", updated.entries.first().problem)
            assertEquals("English new", updated.entries.single { it.key == "new.translation" }.value)
            assertEquals(mapOf("new.translation" to "English new"), updated.awaitingTranslations())

            updatedBytes[updatedBytes.indexOf(0xff.toByte())] = '!'.code.toByte()
            Files.write(path, updatedBytes)
            val repaired = readInstalledCatalog(path)
            assertEquals("damaged !", repaired.entries.first().value)

            val repeated = syncCatalog(updated, english, markStubs = true)
            assertEquals(sync.source, repeated.source)
            assertEquals(0, repeated.additions)
        }
    }

    @Test
    fun separatesContinuationWhenSelectedLfFollowsAnExistingLoneCr() {
        val source = "owner=ok\nknown.translation=translated\\\r"
        val document = parseInstalledCatalog(source)

        assertEquals("\n", document.newline)
        assertTrue(document.hasUnterminatedContinuation)

        val sync = syncCatalog(document, english, markStubs = true)
        val updated = document.reparse(sync.source)

        assertEquals("translated", updated.entries.single { it.key == "known.translation" }.value)
        assertEquals("English new", updated.entries.single { it.key == "new.translation" }.value)
        assertEquals(mapOf("new.translation" to "English new"), updated.awaitingTranslations())
    }

    @Test
    fun continuationMatchingUnknownMarkerBelongsToThePreviousValue() {
        val marker = "# [ShareControl:unknown] Unknown message in this version."
        val prefix = listOf("""known.translation=Texto\""", marker, "").joinToString("\r\n")
        val current = english + ("another.key" to ReferenceTemplate("Other", emptySet()))
        for (key in listOf("another.key", "retired.key")) {
            val source = "$prefix$key=Otro\r\n"
            val sync = syncCatalog(parseInstalledCatalog(source), current, markStubs = true)
            val expected = if (key in current) source else "$prefix$marker\r\n$key=Otro\r\n"
            assertTrue(sync.source.startsWith(expected))
            assertEquals(if (key in current) 0 else 1, sync.annotated)
            val updated = parseInstalledCatalog(sync.source)
            assertEquals("Texto$marker", updated.entries.first().value)
            assertEquals("English new", updated.awaitingTranslations()["new.translation"])
            assertEquals(sync.source, syncCatalog(updated, current, markStubs = true).source)
        }
    }

    @Test
    fun restoringKeyOnlyRemovesTheMarkerAndPreservesOwnerComments() {
        val original = "# owner\r\nknown.translation=Original\r\n"
        val retired = syncCatalog(parseInstalledCatalog(original), emptyMap(), markStubs = true)
        val edited = retired.source.replace("known.translation=", "! note\r\n\r\nknown.translation=")
        val restored = syncCatalog(parseInstalledCatalog(edited), english, markStubs = true)

        assertEquals(1, restored.cleared)
        assertTrue(restored.source.startsWith(original.replace("# owner", "# owner\r\n! note\r\n")))
    }

    private companion object {
        val english =
            mapOf(
                "known.translation" to ReferenceTemplate("English known", emptySet()),
                "new.translation" to ReferenceTemplate("English new", emptySet()),
            )
    }
}

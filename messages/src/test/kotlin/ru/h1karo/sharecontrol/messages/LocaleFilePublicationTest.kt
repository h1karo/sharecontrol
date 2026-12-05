// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.messages

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.IOException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.Path

internal class LocaleFilePublicationTest {
    @TempDir
    lateinit var directory: Path

    @Test
    fun incompleteExportLeavesTheShippedFileAvailableForRetry() {
        val english = directory.resolve("en.properties")
        val catalog = "base.version=Version {version}\nbase.usage=Usage\n"
        assertThrows(IOException::class.java) {
            publishLocaleFile(english, original = null) { staged ->
                Files.writeString(staged, "base.version=Vers")
                assertFalse(Files.exists(english))
                throw IOException("Interrupted catalog export")
            }
        }

        assertFalse(Files.exists(english))
        assertEquals(0L, Files.list(directory).use { it.count() })

        publishLocaleFile(english, original = null, updated = catalog)

        assertEquals(catalog, Files.readString(english))
    }

    @Test
    fun firstExportPreservesAFileCreatedAfterStagingStarted() {
        val english = directory.resolve("en.properties")
        val ownerCatalog = "base.usage=Written by the owner\n"
        assertThrows(FileAlreadyExistsException::class.java) {
            publishLocaleFile(english, original = null) { staged ->
                Files.writeString(staged, "base.usage=Packaged version\n")
                Files.writeString(english, ownerCatalog)
            }
        }

        assertEquals(ownerCatalog, Files.readString(english))
        assertEquals(1L, Files.list(directory).use { it.count() })
    }

    @Test
    fun editorSaveDuringStagingLeavesTheOwnersVersionInPlace() {
        val spanish = directory.resolve("es.properties")
        Files.writeString(spanish, "base.usage=Primera")
        val baseline = Files.readAllBytes(spanish)
        val edited = "base.usage=Desde el editor"
        assertThrows(IOException::class.java) {
            publishLocaleFile(spanish, baseline) { staged ->
                Files.writeString(staged, "base.usage=Primera\nbase.help=Help")
                Files.writeString(spanish, edited)
            }
        }

        assertEquals(edited, Files.readString(spanish))
    }
}

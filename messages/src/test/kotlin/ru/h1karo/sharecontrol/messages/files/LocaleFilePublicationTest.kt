// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.messages.files

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledOnOs
import org.junit.jupiter.api.condition.OS
import org.junit.jupiter.api.io.TempDir
import ru.h1karo.sharecontrol.messages.catalog.properties.readInstalledCatalog
import java.io.IOException
import java.nio.file.DirectoryNotEmptyException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.Path

internal class LocaleFilePublicationTest {
    @TempDir
    lateinit var directory: Path

    @Test
    @EnabledOnOs(OS.LINUX)
    fun rejectsNamedPipesBeforeOpeningThem() {
        val pipe = directory.resolve("es.properties")
        assertEquals(0, ProcessBuilder("mkfifo", pipe.toString()).start().waitFor())
        assertThrows(IOException::class.java) { requireRegularLocaleFile(pipe) }
    }

    @Test
    fun rejectsNonRegularCatalogAndHistoryWithoutReadingOrReplacingThem() {
        val path = Files.createDirectory(directory.resolve("es.properties"))
        val error = assertThrows(IOException::class.java) { readInstalledCatalog(path) }
        assertEquals("Expected a regular file at $path", error.message)
        assertThrows(IOException::class.java) { readLocaleFile(path) }
        assertThrows(IOException::class.java) { publishLocaleFile(path, byteArrayOf(), "replacement") }
        assertEquals(1L, Files.list(directory).use { it.count() })
        assertEquals(0L, Files.list(path).use { it.count() })
    }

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
    fun stagingFailureRetainsTheCleanupFailure() {
        val target = directory.resolve("es.properties")
        val interrupted = IOException("Interrupted export")
        val failure =
            assertThrows(IOException::class.java) {
                publishLocaleFile(target, original = null) { staged ->
                    Files.delete(staged)
                    Files.createDirectory(staged)
                    Files.createFile(staged.resolve("occupied"))
                    throw interrupted
                }
            }

        assertSame(interrupted, failure)
        assertEquals(DirectoryNotEmptyException::class.java, failure.suppressed.single().javaClass)
        assertFalse(Files.exists(target))
    }

    @Test
    fun bytePublicationPreservesMalformedInputAndNeverOverwritesAnExistingBackup() {
        val backup = directory.resolve("locale-history.saved.bak")
        val bytes = byteArrayOf(0, -1, 13, 10)
        publishLocaleFile(backup, null, bytes)
        assertThrows(FileAlreadyExistsException::class.java) {
            publishLocaleFile(backup, null, byteArrayOf(1))
        }
        assertArrayEquals(bytes, Files.readAllBytes(backup))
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

// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.messages.files

import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.COPY_ATTRIBUTES
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file.StandardOpenOption.WRITE
import java.nio.file.attribute.BasicFileAttributes

internal fun readLocaleFile(path: Path): ByteArray? =
    try {
        readRegularLocaleFile(path)
    } catch (_: NoSuchFileException) {
        null
    }

internal fun readRegularLocaleFile(path: Path): ByteArray {
    requireRegularLocaleFile(path)
    return Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS).use { it.readBytes() }
}

// Opening a named pipe can block the server thread before a single byte is read.
internal fun requireRegularLocaleFile(path: Path) {
    val attributes = Files.readAttributes(path, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
    if (!attributes.isRegularFile) {
        throw IOException("Expected a regular file at $path")
    }
}

/** Stage in the target directory and compare the baseline as close to publication as possible. */
internal fun publishLocaleFile(
    path: Path,
    original: ByteArray?,
    updated: String,
) = publishLocaleFile(path, original) { staged -> Files.writeString(staged, updated) }

internal fun publishLocaleFile(
    path: Path,
    original: ByteArray?,
    updated: ByteArray,
) = publishLocaleFile(path, original) { staged -> Files.write(staged, updated) }

/** @throws IOException if the flushed copy cannot be verified or published under a new name. */
internal fun publishLocaleBackup(
    path: Path,
    bytes: ByteArray,
    writeStaged: (Path) -> Unit = { Files.write(it, bytes) },
) = publishLocaleFile(path, original = null, expectedCopy = bytes, writeStaged = writeStaged)

/** @throws IOException if the copy cannot be read as a regular file or differs from the captured bytes. */
internal fun verifyLocaleBackup(
    path: Path,
    bytes: ByteArray,
) {
    val copy = readRegularLocaleFile(path)
    if (!copy.contentEquals(bytes)) {
        throw IOException("Backup bytes differ from the original history")
    }
}

internal fun publishLocaleFile(
    path: Path,
    original: ByteArray?,
    expectedCopy: ByteArray? = null,
    writeStaged: (Path) -> Unit,
) {
    Files.createDirectories(path.parent)
    val staged = Files.createTempFile(path.parent, ".sharecontrol-", ".tmp")
    val publication = runCatching { publishStaged(path, original, staged, expectedCopy, writeStaged) }
    // A completed publication stays successful even if its temporary link cannot be removed.
    runCatching { Files.deleteIfExists(staged) }.onFailure { cleanup ->
        publication.exceptionOrNull()?.addSuppressed(cleanup)
    }
    publication.getOrThrow()
}

private fun publishStaged(
    path: Path,
    original: ByteArray?,
    staged: Path,
    expectedCopy: ByteArray?,
    writeStaged: (Path) -> Unit,
) {
    try {
        if (original != null) {
            requireRegularLocaleFile(path)
            Files.copy(path, staged, REPLACE_EXISTING, COPY_ATTRIBUTES)
        }

        writeStaged(staged)
        FileChannel.open(staged, WRITE).use { it.force(true) }
        if (expectedCopy != null) {
            verifyLocaleBackup(staged, expectedCopy)
        }

        if (original == null) {
            // Linking publishes the complete file and fails if a concurrent creator won.
            Files.createLink(path, staged)
        } else {
            if (Files.isSymbolicLink(path) || readLocaleFile(path)?.contentEquals(original) != true) {
                throw IOException("The target changed before publication or is a symbolic link")
            }

            Files.move(staged, path, ATOMIC_MOVE, REPLACE_EXISTING)
        }
    } catch (failure: UnsupportedOperationException) {
        throw IOException("The filesystem does not support atomic publication", failure)
    }
}

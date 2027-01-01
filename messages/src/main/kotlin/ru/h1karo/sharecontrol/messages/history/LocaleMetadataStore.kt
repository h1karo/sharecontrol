// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.messages.history

import ru.h1karo.sharecontrol.messages.files.publishLocaleBackup
import ru.h1karo.sharecontrol.messages.files.publishLocaleFile
import ru.h1karo.sharecontrol.messages.files.readLocaleFile
import ru.h1karo.sharecontrol.messages.files.verifyLocaleBackup
import java.io.IOException
import java.nio.file.Path
import java.util.UUID
import java.util.logging.Logger

internal class LocaleMetadataStore(
    dataDirectory: Path,
    private val logger: Logger,
    private val publishBackup: (Path, ByteArray) -> Unit = ::publishLocaleBackup,
    private val publish: (Path, ByteArray?, ByteArray) -> Unit = ::publishLocaleFile,
) {
    val path: Path = dataDirectory.resolve("locale-history.properties")

    sealed class Loaded {
        data object Missing : Loaded()

        class Valid(
            val bytes: ByteArray,
            val metadata: LocaleMetadata,
        ) : Loaded()

        class Invalid(
            val bytes: ByteArray,
            val cause: IllegalArgumentException,
        ) : Loaded()

        fun findMetadata(): LocaleMetadata? = (this as? Valid)?.metadata
    }

    /** @throws IOException if the file cannot be safely read. */
    fun read(): Loaded {
        val bytes = readLocaleFile(path) ?: return Loaded.Missing
        return try {
            Loaded.Valid(bytes, LocaleHistoryCodec.decode(bytes))
        } catch (failure: IllegalArgumentException) {
            Loaded.Invalid(bytes, failure)
        }
    }

    /**
     * Publish only against the observed bytes or absence. An invalid source must have a verified copy first.
     * @throws IOException if preservation, verification or conditional publication fails.
     */
    fun write(
        loaded: Loaded,
        metadata: LocaleMetadata,
    ) {
        val updated = LocaleHistoryCodec.encode(metadata).toByteArray()
        when (loaded) {
            Loaded.Missing -> publish(path, null, updated)
            is Loaded.Valid -> publish(path, loaded.bytes, updated)
            is Loaded.Invalid -> replaceInvalid(loaded, updated)
        }
    }

    private fun replaceInvalid(
        loaded: Loaded.Invalid,
        updated: ByteArray,
    ) {
        val backup = path.resolveSibling("locale-history.${UUID.randomUUID()}.bak")
        val reason = loaded.cause.message
        saveVerifiedCopy(backup, loaded)

        try {
            publish(path, loaded.bytes, updated)
        } catch (failure: IOException) {
            throw IOException("$reason. Original saved to $backup. Check $path before retrying.", failure)
        }

        logger.warnHistory("$reason. Original saved to $backup. Started new locale history without prior approvals.")
    }

    private fun saveVerifiedCopy(
        backup: Path,
        loaded: Loaded.Invalid,
    ) {
        val reason = loaded.cause.message
        try {
            publishBackup(backup, loaded.bytes)
        } catch (failure: IOException) {
            val message = "$reason. Cannot save backup to $backup. Original history was not replaced."
            throw IOException("$message Check file access and free space.", failure)
        }

        try {
            verifyLocaleBackup(backup, loaded.bytes)
        } catch (failure: IOException) {
            val message = "$reason. Unverified backup at $backup. Original history was not replaced."
            throw IOException("$message Preserve both files and retry.", failure)
        }
    }
}

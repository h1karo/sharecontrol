// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.messages.history

import ru.h1karo.sharecontrol.messages.catalog.properties.readCatalogProperties
import ru.h1karo.sharecontrol.messages.files.publishLocaleFile
import ru.h1karo.sharecontrol.messages.files.readLocaleFile
import java.nio.file.Path

internal class LocaleMetadataStore(
    dataDirectory: Path,
) {
    val path: Path = dataDirectory.resolve("locale-history.properties")

    fun read(): Loaded {
        val bytes = readLocaleFile(path) ?: return Loaded(null, null)
        val metadata =
            try {
                LocaleMetadata.decode(readCatalogProperties(path.toString(), bytes.inputStream()))
            } catch (_: IllegalArgumentException) {
                null
            }
        return Loaded(bytes, metadata)
    }

    fun write(
        loaded: Loaded,
        metadata: LocaleMetadata,
    ) {
        publishLocaleFile(path, loaded.bytes, metadata.encode())
    }

    class Loaded(
        val bytes: ByteArray?,
        val metadata: LocaleMetadata?,
    )
}

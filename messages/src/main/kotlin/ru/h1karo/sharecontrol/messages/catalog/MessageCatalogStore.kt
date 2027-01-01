// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.messages.catalog

import ru.h1karo.sharecontrol.messages.LocaleSettings
import ru.h1karo.sharecontrol.messages.MessageCatalogSnapshot
import ru.h1karo.sharecontrol.messages.MessageDomain
import ru.h1karo.sharecontrol.messages.ReferenceTemplate
import ru.h1karo.sharecontrol.messages.files.publishLocaleFile
import java.io.IOException
import java.nio.file.Path

/** Validates the packaged English reference and builds candidates without publishing them. */
class MessageCatalogStore internal constructor(
    domains: Set<MessageDomain>,
    private val publishMissing: (Path, String) -> Unit,
) {
    internal constructor(domains: Set<MessageDomain>) : this(domains, { path, source ->
        publishLocaleFile(path, original = null, updated = source)
    })

    private val bundled by lazy(BundledCatalogReader(domains)::read)

    fun reference(): Map<String, ReferenceTemplate> = bundled.reference

    fun loadPackaged(locales: LocaleSettings): MessageCatalogSnapshot =
        MessageCatalogSnapshot(bundled.reference, bundled.catalogs, locales, Path.of("config.yml"), emptyList())

    /**
     * Publish missing shipped catalogs at startup, then discover the owner's files again.
     * @throws IOException if the locale directory cannot be created or listed
     */
    @Throws(IOException::class)
    fun installAndLoad(
        dataDirectory: Path,
        locales: LocaleSettings,
    ): MessageCatalogSnapshot {
        val exported = ShippedCatalogExporter(bundled, publishMissing).exportMissing(dataDirectory.resolve("locales"))
        return readCandidate(dataDirectory, locales, exported)
    }

    /**
     * Read only the installed files, including on reload.
     * @throws IOException if the locale directory cannot be listed
     */
    @Throws(IOException::class)
    fun loadInstalled(
        dataDirectory: Path,
        locales: LocaleSettings,
    ): MessageCatalogSnapshot = readCandidate(dataDirectory, locales, null)

    private fun readCandidate(
        dataDirectory: Path,
        locales: LocaleSettings,
        exported: ShippedCatalogExporter.Result?,
    ): MessageCatalogSnapshot {
        val reference = bundled.reference
        val diagnostics = exported?.diagnostics.orEmpty().toMutableList()
        val installed = InstalledCatalogReader(reference).read(dataDirectory.resolve("locales"), diagnostics)
        val configPath = dataDirectory.resolve("config.yml")
        // A discovered file wins even when empty or invalid.
        val catalogs = exported?.fallback.orEmpty() + installed
        return MessageCatalogSnapshot(reference, catalogs, locales, configPath, diagnostics.distinct())
    }
}

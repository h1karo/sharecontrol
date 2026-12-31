// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.messages.catalog

import ru.h1karo.sharecontrol.messages.CatalogDiagnostic
import ru.h1karo.sharecontrol.messages.LocaleSettings
import ru.h1karo.sharecontrol.messages.MessageCatalogSnapshot
import ru.h1karo.sharecontrol.messages.MessageDomain
import ru.h1karo.sharecontrol.messages.ReferenceTemplate
import java.nio.file.Path

/** Validates the packaged English reference and builds candidates without publishing them. */
class MessageCatalogStore internal constructor(
    domains: Set<MessageDomain>,
) {
    private val bundled by lazy(BundledCatalogReader(domains)::read)

    fun reference(): Map<String, ReferenceTemplate> = bundled.reference

    fun loadPackaged(locales: LocaleSettings): MessageCatalogSnapshot =
        MessageCatalogSnapshot(bundled.reference, bundled.catalogs, locales, Path.of("config.yml"), emptyList())

    /**
     * Export only at startup. Per-file failures become diagnostics on the candidate.
     * @throws java.io.IOException if the locale directory cannot be created or listed
     */
    @Throws(java.io.IOException::class)
    fun loadInstalled(
        dataDirectory: Path,
        locales: LocaleSettings,
        exportShipped: Boolean,
    ): MessageCatalogSnapshot {
        val reference = bundled.reference
        val directory = dataDirectory.resolve("locales")
        val diagnostics = mutableListOf<CatalogDiagnostic>()
        val failedExports =
            if (exportShipped) {
                ShippedCatalogExporter(bundled).exportMissing(directory, diagnostics)
            } else {
                emptyMap()
            }

        val installed = InstalledCatalogReader(reference).read(directory, diagnostics)
        val configPath = dataDirectory.resolve("config.yml")
        // A file discovered after export always takes precedence, even if it is empty or invalid.
        return MessageCatalogSnapshot(reference, failedExports + installed, locales, configPath, diagnostics.distinct())
    }
}

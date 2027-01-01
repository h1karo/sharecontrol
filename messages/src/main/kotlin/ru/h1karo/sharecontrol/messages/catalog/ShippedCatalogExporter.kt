// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.messages.catalog

import ru.h1karo.sharecontrol.messages.CatalogDiagnostic
import ru.h1karo.sharecontrol.messages.catalog.properties.catalogProperty
import ru.h1karo.sharecontrol.messages.parseLocaleTag
import java.io.IOException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.Path

internal class ShippedCatalogExporter(
    private val bundled: BundledCatalogReader.BundledCatalogs,
    private val publishMissing: (Path, String) -> Unit,
) {
    class Result(
        val fallback: Map<String, Map<String, String>>,
        val diagnostics: List<CatalogDiagnostic>,
    )

    fun exportMissing(directory: Path): Result {
        val diagnostics = mutableListOf<CatalogDiagnostic>()
        Files.createDirectories(directory)
        val installed = installedCatalogPaths(directory)
        val failed = mutableMapOf<String, Map<String, String>>()
        for ((locale, templates) in bundled.catalogs) {
            if (locale in installed) {
                continue
            }

            val tag = checkNotNull(parseLocaleTag(locale)).toLanguageTag()
            val path = directory.resolve("$tag.properties")
            val source =
                bundled.reference.entries.joinToString("\n", postfix = "\n") { (key, english) ->
                    catalogProperty(key, templates[key] ?: english.text)
                }

            try {
                publishMissing(path, source)
            } catch (_: FileAlreadyExistsException) {
                // A file appeared after discovery. Its bytes belong to the owner.
            } catch (failure: IOException) {
                failed[locale] = templates
                val reason =
                    "Cannot export shipped catalog. ${failure.message.orEmpty()} " +
                        "Using the packaged catalog if the file is absent. " +
                        "Check write access and hard-link support, or copy this catalog from " +
                        "a working installation of the same version."
                diagnostics.add(CatalogDiagnostic(locale, path, null, reason))
            }
        }

        return Result(failed, diagnostics)
    }
}

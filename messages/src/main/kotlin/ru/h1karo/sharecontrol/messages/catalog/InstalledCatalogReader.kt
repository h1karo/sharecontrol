// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.messages.catalog

import ru.h1karo.sharecontrol.messages.CatalogDiagnostic
import ru.h1karo.sharecontrol.messages.ReferenceTemplate
import ru.h1karo.sharecontrol.messages.catalog.properties.readInstalledCatalog
import java.io.IOException
import java.nio.file.Path

internal class InstalledCatalogReader(
    private val reference: Map<String, ReferenceTemplate>,
) {
    fun read(
        directory: Path,
        diagnostics: MutableList<CatalogDiagnostic>,
    ): Map<String, Map<String, String>> =
        installedCatalogPaths(directory).mapValues { (locale, paths) ->
            val path = paths.first()
            for (other in paths.drop(1)) {
                diagnostics.add(CatalogDiagnostic(locale, other, null, "Duplicate locale filename. Using '$path'."))
            }

            loadInstalledFile(locale, path, diagnostics)
        }

    private fun loadInstalledFile(
        locale: String,
        path: Path,
        diagnostics: MutableList<CatalogDiagnostic>,
    ): Map<String, String> {
        val document =
            try {
                readInstalledCatalog(path)
            } catch (failure: IOException) {
                val reason = "Cannot read catalog as UTF-8. Using packaged English. ${failure.message.orEmpty()}"
                diagnostics.add(CatalogDiagnostic(locale, path, null, reason))
                return emptyMap()
            }

        val assessment = EntryAssessment(document, reference)
        for (reason in assessment.malformed) {
            diagnostics.add(CatalogDiagnostic(locale, path, null, reason))
        }

        return buildMap {
            for ((key, entry) in assessment.present) {
                if (entry.duplicate) {
                    diagnostics.add(CatalogDiagnostic(locale, path, key, "Duplicate full key"))
                }

                if (entry.template == null) {
                    val reason = "This message does not exist in this version."
                    diagnostics.add(CatalogDiagnostic(locale, path, key, reason))
                }

                for (reason in entry.problems) {
                    diagnostics.add(CatalogDiagnostic(locale, path, key, reason))
                }

                entry.usableValue?.let { put(key, it) }
            }

            for (key in assessment.missing) {
                diagnostics.add(CatalogDiagnostic(locale, path, key, "Missing full key"))
            }
        }
    }
}

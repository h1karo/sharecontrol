// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.messages.maintenance

import ru.h1karo.sharecontrol.messages.ReferenceTemplate
import ru.h1karo.sharecontrol.messages.catalog.EntryAssessment
import ru.h1karo.sharecontrol.messages.catalog.properties.CatalogDocument
import ru.h1karo.sharecontrol.messages.history.LocaleMetadata
import ru.h1karo.sharecontrol.messages.history.localeFingerprint
import ru.h1karo.sharecontrol.messages.maintenance.LocaleCatalogSync.awaitingTranslations

internal class CatalogAssessment(
    private val entries: EntryAssessment,
    val diagnostics: List<Diagnostic>,
    val awaiting: Map<String, String>,
) {
    data class Diagnostic(
        val key: String?,
        val line: LocaleReportLine,
    )

    fun findReview(
        locale: String,
        key: String,
        history: LocaleMetadata,
    ): Review? {
        val entry = entries.present[key]
        val template = entry?.template
        val translation = entry?.uniqueValue
        if (template == null || translation == null || key in awaiting) {
            return null
        }

        val id = "$locale.$key"
        val fingerprint = approvalFingerprint(id, template, translation)
        return if (history.approvals[id] == fingerprint) {
            null
        } else {
            Review(id, fingerprint, template, translation, eligible = entry.usableValue != null)
        }
    }

    private fun approvalFingerprint(
        id: String,
        template: ReferenceTemplate,
        translation: String,
    ): String {
        val parameters = template.parameters.sorted().joinToString(",")
        return localeFingerprint(listOf(id, template.text, parameters, translation))
    }

    data class Review(
        val id: String,
        val fingerprint: String,
        val template: ReferenceTemplate,
        val translation: String,
        val eligible: Boolean,
    )
}

internal fun assessCatalog(
    document: CatalogDocument,
    path: String,
    english: Map<String, ReferenceTemplate>,
    history: LocaleMetadata?,
): CatalogAssessment {
    val entries = EntryAssessment(document, english)
    val diagnostics =
        buildList {
            for (problem in entries.malformed) {
                add(invalidEntry(path, null, problem))
            }

            for ((key, entry) in entries.present.toSortedMap()) {
                if (entry.duplicate) {
                    add(CatalogAssessment.Diagnostic(key, report("duplicate", "path" to path, "key" to key)))
                }

                if (entry.template == null) {
                    add(unknownEntry(key, path, history))
                }

                for (problem in entry.problems) {
                    add(invalidEntry(path, key, problem))
                }
            }

            for (key in entries.missing.sorted()) {
                val added = history?.previous?.templates?.containsKey(key) == false
                val message = if (added) "new-missing" else "missing"
                val template = english.getValue(key).text
                val line = report(message, "path" to path, "key" to key, "english" to template)
                add(CatalogAssessment.Diagnostic(key, line))
            }
        }

    val awaiting = document.awaitingTranslations().filterKeys { it in english }
    return CatalogAssessment(entries, diagnostics.distinct(), awaiting)
}

private fun invalidEntry(
    path: String,
    key: String?,
    problem: String,
): CatalogAssessment.Diagnostic =
    CatalogAssessment.Diagnostic(
        key,
        report("invalid-entry", "path" to path, "key" to (key ?: "?"), "reason" to problem),
    )

private fun unknownEntry(
    key: String,
    path: String,
    history: LocaleMetadata?,
): CatalogAssessment.Diagnostic {
    val previous = history?.previous?.templates?.get(key)
    val lastKnown = history?.removed?.get(key)
    val line =
        when {
            previous != null -> report("removed", "path" to path, "key" to key, "english" to previous.text)
            lastKnown != null -> report("unknown-history", "path" to path, "key" to key, "english" to lastKnown.text)
            else -> report("unknown", "path" to path, "key" to key)
        }
    return CatalogAssessment.Diagnostic(key, line)
}

// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.messages.maintenance

import ru.h1karo.sharecontrol.messages.ReferenceTemplate
import ru.h1karo.sharecontrol.messages.catalog.EntryAssessment
import ru.h1karo.sharecontrol.messages.catalog.properties.CatalogDocument
import ru.h1karo.sharecontrol.messages.history.LocaleMetadata
import ru.h1karo.sharecontrol.messages.history.localeFingerprint
import ru.h1karo.sharecontrol.messages.maintenance.CatalogAssessment.Diagnostic
import ru.h1karo.sharecontrol.messages.maintenance.LocaleCatalogSync.awaitingTranslations

internal class CatalogAssessment(
    private val entries: EntryAssessment,
    val diagnostics: List<Diagnostic>,
    val awaiting: Map<String, String>,
) {
    sealed class Diagnostic(
        val key: String?,
    ) {
        class Invalid(
            key: String?,
            val reason: String,
        ) : Diagnostic(key)

        class Duplicate(
            key: String,
        ) : Diagnostic(key)

        class Unknown(
            key: String,
            val previous: ReferenceTemplate? = null,
            val lastKnown: ReferenceTemplate? = null,
        ) : Diagnostic(key)

        class Missing(
            key: String,
            val english: String,
            val added: Boolean,
        ) : Diagnostic(key)

        class Pending(
            key: String,
        ) : Diagnostic(key)
    }

    fun findings(scope: LocaleApprovalScope): List<Diagnostic> {
        val scoped = diagnostics.filter { scope.includes(it.key) }
        if (scope !is LocaleApprovalScope.Key || scoped.isNotEmpty()) {
            return scoped
        }

        val key = scope.key
        return when {
            key !in entries.present -> listOf(Diagnostic.Unknown(key))
            key in awaiting -> listOf(Diagnostic.Pending(key))
            else -> emptyList()
        }
    }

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
    english: Map<String, ReferenceTemplate>,
    history: LocaleMetadata?,
): CatalogAssessment {
    val entries = EntryAssessment(document, english)
    val diagnostics = mutableListOf<Diagnostic>()
    for (problem in entries.malformed) {
        diagnostics.add(Diagnostic.Invalid(null, problem))
    }

    for ((key, entry) in entries.present.toSortedMap()) {
        if (entry.duplicate) {
            diagnostics.add(Diagnostic.Duplicate(key))
        }

        if (entry.template == null) {
            diagnostics.add(Diagnostic.Unknown(key, history?.previous?.templates?.get(key), history?.removed?.get(key)))
        }

        for (problem in entry.problems) {
            diagnostics.add(Diagnostic.Invalid(key, problem))
        }
    }

    for (key in entries.missing.sorted()) {
        val added = history?.previous?.templates?.containsKey(key) == false
        diagnostics.add(Diagnostic.Missing(key, english.getValue(key).text, added))
    }

    val awaiting = document.awaitingTranslations().filterKeys { it in english }
    return CatalogAssessment(entries, diagnostics, awaiting)
}

// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.messages

internal data class CatalogAssessment(
    val entries: Map<String, List<CatalogEntry>>,
    val diagnostics: List<LocaleCheckDiagnostic>,
    val awaiting: Map<String, String>,
) {
    fun uniqueValue(key: String): String? =
        entries[key]
            ?.singleOrNull()
            ?.value

    fun canApprove(key: String): Boolean {
        val validEntry = uniqueValue(key) != null && diagnostics.none { it.key == key }
        return validEntry && key !in awaiting
    }
}

internal data class LocaleCheckDiagnostic(
    val key: String?,
    val line: LocaleReportLine,
)

internal fun assessCatalog(
    document: CatalogDocument,
    path: String,
    english: Map<String, ReferenceTemplate>,
    history: LocaleMetadata?,
): CatalogAssessment {
    val entries = document.entries.filter { it.key != null }.groupBy { requireNotNull(it.key) }
    val diagnostics =
        buildList {
            for (entry in document.entries) {
                val problem = entry.problem ?: continue
                add(invalidEntry(path, entry.key, problem))
            }

            for ((key, group) in entries.toSortedMap()) {
                if (group.size > 1) {
                    add(LocaleCheckDiagnostic(key, report("duplicate", "path" to path, "key" to key)))
                }

                val template = english[key]
                if (template == null) {
                    add(unknownEntry(key, path, history))
                } else {
                    val problem = group.singleOrNull()?.value?.let(template::problem)
                    if (problem != null) {
                        add(invalidEntry(path, key, problem))
                    }
                }
            }

            for (key in (english.keys - entries.keys).sorted()) {
                val added = history?.previous?.templates?.containsKey(key) == false
                val message = if (added) "new-missing" else "missing"
                val template = english.getValue(key).text
                val line = report(message, "path" to path, "key" to key, "english" to template)
                add(LocaleCheckDiagnostic(key, line))
            }
        }

    val awaiting = document.awaitingTranslations().filterKeys { it in english }
    return CatalogAssessment(entries, diagnostics.distinct(), awaiting)
}

private fun invalidEntry(
    path: String,
    key: String?,
    problem: String,
): LocaleCheckDiagnostic =
    LocaleCheckDiagnostic(
        key,
        report("invalid-entry", "path" to path, "key" to (key ?: "?"), "reason" to problem),
    )

private fun unknownEntry(
    key: String,
    path: String,
    history: LocaleMetadata?,
): LocaleCheckDiagnostic {
    val previous = history?.previous?.templates?.get(key)
    val lastKnown = history?.removed?.get(key)
    val line =
        when {
            previous != null -> report("removed", "path" to path, "key" to key, "english" to previous.text)
            lastKnown != null -> report("unknown-history", "path" to path, "key" to key, "english" to lastKnown.text)
            else -> report("unknown", "path" to path, "key" to key)
        }
    return LocaleCheckDiagnostic(key, line)
}

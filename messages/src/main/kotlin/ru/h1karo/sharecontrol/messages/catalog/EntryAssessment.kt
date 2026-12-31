// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.messages.catalog

import ru.h1karo.sharecontrol.messages.ReferenceTemplate
import ru.h1karo.sharecontrol.messages.catalog.properties.CatalogDocument
import ru.h1karo.sharecontrol.messages.catalog.properties.CatalogEntry

/** Classify in physical encounter order. Administration sorts the same facts by key. */
internal class EntryAssessment(
    document: CatalogDocument,
    reference: Map<String, ReferenceTemplate>,
) {
    val malformed =
        document.entries
            .filter { it.key == null }
            .mapNotNull(CatalogEntry::problem)
            .distinct()
    val present =
        document.entries
            .filter { it.key != null }
            .groupBy { requireNotNull(it.key) }
            .mapValues { (key, matches) -> Entry(reference[key], matches) }
    val missing = reference.keys - present.keys

    class Entry(
        val template: ReferenceTemplate?,
        matches: List<CatalogEntry>,
    ) {
        val duplicate = matches.size > 1
        val problems = matches.mapNotNull { it.problem ?: template?.problem(checkNotNull(it.value)) }.distinct()

        // A readable translation with mismatched arguments still participates in history review.
        val uniqueValue = matches.singleOrNull()?.value
        val usableValue = uniqueValue?.takeIf { template != null && problems.isEmpty() }
    }
}

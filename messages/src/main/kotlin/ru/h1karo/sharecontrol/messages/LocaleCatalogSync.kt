// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.messages

import java.io.IOException

private const val UNKNOWN_MARKER = "# [ShareControl:unknown] Unknown message in this version."

internal fun CatalogDocument.awaitingTranslations(): Map<String, String> =
    buildMap {
        for ((index, entry) in this@awaitingTranslations.entries.withIndex()) {
            val key = entry.key
            val value = entry.value
            if (key == null || value == null) {
                continue
            }

            val pending = findMarker(index) { it.startsWith("# [ShareControl:todo ") && it == todoMarker(key, value) }
            if (pending != null) {
                put(key, value)
            }
        }
    }

internal data class CatalogSync(
    val source: String,
    val additions: Int,
    val annotated: Int,
    val cleared: Int,
)

internal fun syncCatalog(
    document: CatalogDocument,
    english: Map<String, ReferenceTemplate>,
    markStubs: Boolean,
): CatalogSync {
    val present = document.entries.mapNotNull(CatalogEntry::key).toSet()
    val missing = english.keys.minus(present).sorted()
    val edits = document.markerEdits(english.keys)
    val updated = StringBuilder(document.source)
    for (edit in edits.asReversed()) {
        updated.replace(edit.start, edit.end, edit.text)
    }

    if (missing.isNotEmpty()) {
        appendMissing(updated, missing, english, document, markStubs)
    }

    val source = updated.toString()
    if (source != document.source) {
        if (document.entries.any { it.key == null }) {
            throw IOException("The file contains an unreadable property key")
        }

        verifySync(document, source, missing, english)
    }

    return CatalogSync(
        source,
        missing.size,
        edits.count { it.text.isNotEmpty() },
        edits.count { it.text.isEmpty() },
    )
}

private fun CatalogDocument.markerEdits(currentKeys: Set<String>): List<CatalogEdit> =
    buildList {
        for ((index, entry) in entries.withIndex()) {
            val key = entry.key ?: continue
            val attached = findMarker(index) { it == UNKNOWN_MARKER }
            if (key in currentKeys && attached != null) {
                add(attached)
            } else if (key !in currentKeys && attached == null) {
                add(CatalogEdit(entry.start, entry.start, UNKNOWN_MARKER + newline))
            }
        }
    }

private fun appendMissing(
    updated: StringBuilder,
    missing: List<String>,
    english: Map<String, ReferenceTemplate>,
    document: CatalogDocument,
    markStubs: Boolean,
) {
    if (updated.isNotEmpty() && updated.last() != '\r' && updated.last() != '\n') {
        updated.append(document.newline)
    }

    if (document.hasUnterminatedContinuation) {
        updated.appendBoundaryNewline(document.newline)
    }

    for (key in missing) {
        val template = english.getValue(key).text
        if (markStubs) {
            updated.append(todoMarker(key, template)).append(document.newline)
        }

        updated.append(document.propertyLine(key, template)).append(document.newline)
    }
}

private fun StringBuilder.appendBoundaryNewline(newline: String) {
    val endsWithCarriageReturn = lastOrNull() == '\r'
    append(newline)
    if (endsWithCarriageReturn && newline.startsWith('\n')) {
        append(newline)
    }
}

private fun verifySync(
    original: CatalogDocument,
    updated: String,
    missing: List<String>,
    english: Map<String, ReferenceTemplate>,
) {
    val before = original.entries.map(CatalogEntry::contents)
    val expectedNew = missing.map { Triple(it, english.getValue(it).text, null) }
    val after = original.reparse(updated).entries.map(CatalogEntry::contents)
    if (before + expectedNew != after) {
        throw IOException("The file contains property boundaries that cannot be preserved")
    }
}

private fun CatalogEntry.contents(): Triple<String?, String?, String?> = Triple(key, value, problem)

private fun todoMarker(
    key: String,
    value: String,
): String = "# [ShareControl:todo ${localeFingerprint(listOf(key, value))}] Awaiting translation."

// Only the gap between parsed properties can contain standalone marker comments.
private fun CatalogDocument.findMarker(
    index: Int,
    matches: (String) -> Boolean,
): CatalogEdit? {
    val lowerBound = entries.getOrNull(index - 1)?.end ?: 0
    var offset = entries[index].start
    while (offset > lowerBound) {
        val range = source.previousLine(offset, lowerBound)
        val line = source.substring(range)
        if (matches(line)) {
            return CatalogEdit(start = range.first, end = offset, text = "")
        }

        val trimmed = line.trimStart(' ', '\t', '\u000c')
        if (trimmed.isNotEmpty() && !trimmed.isComment()) {
            break
        }

        offset = range.first
    }

    return null
}

private fun String.previousLine(
    offset: Int,
    lowerBound: Int,
): IntRange {
    var end = offset - 1
    if (this[end] == '\n' && end > lowerBound && this[end - 1] == '\r') {
        end--
    }

    var start = end
    while (start > lowerBound && this[start - 1] !in "\r\n") {
        start--
    }

    return start until end
}

private data class CatalogEdit(
    val start: Int,
    val end: Int,
    val text: String,
)

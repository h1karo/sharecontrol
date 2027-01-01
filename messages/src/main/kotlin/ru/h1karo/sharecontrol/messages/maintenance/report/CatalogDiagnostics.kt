// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.messages.maintenance.report

import ru.h1karo.sharecontrol.messages.maintenance.CatalogAssessment.Diagnostic

internal fun Diagnostic.line(path: String): LocaleReportLine {
    val entry = key ?: "?"
    return when (this) {
        is Diagnostic.Invalid -> report("invalid-entry", "path" to path, "key" to entry, "reason" to reason)
        is Diagnostic.Duplicate -> report("duplicate", "path" to path, "key" to entry)
        is Diagnostic.Pending -> report("cannot-approve-todo", "path" to path, "key" to entry)
        is Diagnostic.Missing -> missingLine(path, entry)
        is Diagnostic.Unknown -> unknownLine(path, entry)
    }
}

private fun Diagnostic.Missing.missingLine(
    path: String,
    entry: String,
): LocaleReportLine {
    val message = if (added) "new-missing" else "missing"
    return report(message, "path" to path, "key" to entry, "english" to english)
}

private fun Diagnostic.Unknown.unknownLine(
    path: String,
    entry: String,
): LocaleReportLine =
    when {
        previous != null -> report("removed", "path" to path, "key" to entry, "english" to previous.text)
        lastKnown != null -> report("unknown-history", "path" to path, "key" to entry, "english" to lastKnown.text)
        else -> report("unknown", "path" to path, "key" to entry)
    }

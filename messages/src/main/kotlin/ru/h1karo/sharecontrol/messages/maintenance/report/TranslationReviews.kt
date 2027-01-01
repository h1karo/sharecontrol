// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.messages.maintenance.report

import ru.h1karo.sharecontrol.messages.ReferenceTemplate
import ru.h1karo.sharecontrol.messages.maintenance.LocaleResult
import ru.h1karo.sharecontrol.messages.maintenance.LocaleResult.Checked.History
import ru.h1karo.sharecontrol.messages.maintenance.LocaleTarget
import java.io.IOException
import java.nio.file.Path

internal fun LocaleResult.Checked.checkLines(): List<LocaleReportLine> =
    buildList {
        history.findDiagnostic()?.let(::add)
        addAll(diagnostics.map { it.line(target.displayPath) })
        for ((key, review) in reviews.toSortedMap()) {
            val earlier = review.earlier
            val line =
                if (earlier == null) {
                    localReviewLine(target, key, review.template, review.translation)
                } else {
                    reviewLine(target, key, earlier, review.template, review.translation)
                }
            add(line)
        }

        for ((key, pending) in awaiting.toSortedMap()) {
            add(awaitingLine(target, key, pending.copied, pending.current))
        }

        if (isEmpty()) {
            add(report("current", "path" to target.displayPath))
        }
    }

private fun History.findDiagnostic(): LocaleReportLine? =
    when (this) {
        History.Available -> null
        is History.Gap -> report("history-gap", "path" to path.toString())
        is History.Unreadable -> historyError(path, cause)
    }

private fun historyError(
    path: Path,
    cause: IOException,
): LocaleReportLine {
    val reason = cause.message ?: cause.javaClass.simpleName
    return report("history-error", "path" to path.toString(), "reason" to reason)
}

private fun reviewLine(
    target: LocaleTarget,
    key: String,
    earlier: ReferenceTemplate,
    template: ReferenceTemplate,
    translation: String,
): LocaleReportLine =
    report(
        "review",
        "path" to target.displayPath,
        "key" to key,
        "old" to earlier.text,
        "new" to template.text,
        "removed" to (earlier.parameters - template.parameters).sorted().joinToString(", "),
        "added" to (template.parameters - earlier.parameters).sorted().joinToString(", "),
        "value" to translation,
        "command" to "/sc locale approve ${target.tag} $key",
    )

private fun localReviewLine(
    target: LocaleTarget,
    key: String,
    template: ReferenceTemplate,
    translation: String,
): LocaleReportLine =
    report(
        "local-review",
        "path" to target.displayPath,
        "key" to key,
        "english" to template.text,
        "value" to translation,
        "command" to "/sc locale approve ${target.tag} $key",
    )

private fun awaitingLine(
    target: LocaleTarget,
    key: String,
    copied: String,
    current: ReferenceTemplate,
): LocaleReportLine =
    if (copied != current.text) {
        report(
            "awaiting-changed",
            "path" to target.displayPath,
            "key" to key,
            "value" to copied,
            "english" to current.text,
        )
    } else {
        report("awaiting", "path" to target.displayPath, "key" to key, "value" to copied)
    }

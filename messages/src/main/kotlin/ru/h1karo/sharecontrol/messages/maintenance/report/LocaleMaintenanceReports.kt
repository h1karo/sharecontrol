// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.messages.maintenance.report

import ru.h1karo.sharecontrol.messages.maintenance.LocaleApprovalScope
import ru.h1karo.sharecontrol.messages.maintenance.LocaleMaintenanceException
import ru.h1karo.sharecontrol.messages.maintenance.LocaleResult
import ru.h1karo.sharecontrol.messages.maintenance.LocaleTarget
import java.io.IOException
import java.nio.file.NoSuchFileException
import java.nio.file.Path

fun reportLines(result: LocaleResult): List<LocaleReportLine> =
    when (result) {
        is LocaleResult.InvalidTag -> listOf(report("invalid-tag", "tag" to result.tag))
        is LocaleResult.Checked -> result.checkLines()
        is LocaleResult.Approval -> result.approvalLines()
        is LocaleResult.Synced -> listOf(result.syncLine())
    }

private fun LocaleResult.Synced.syncLine(): LocaleReportLine =
    report(
        "synced",
        "path" to target.displayPath,
        "added" to additions.toString(),
        "annotated" to annotated.toString(),
        "cleared" to cleared.toString(),
    )

fun LocaleMaintenanceException.lines(): List<LocaleReportLine> {
    val error = fileFailure(path, cause)
    return partial?.approvalLines(error) ?: listOf(error)
}

private fun LocaleResult.Approval.approvalLines(error: LocaleReportLine? = null): List<LocaleReportLine> =
    buildList {
        addAll(diagnostics.map { it.line(target.displayPath) })
        error?.let(::add)
        val findings = if (catalogUnavailable) 1 else diagnostics.size
        add(approvalSummary(target, scope, approved, findings, awaiting))
    }

private fun LocaleApprovalScope.description(): String =
    when (this) {
        is LocaleApprovalScope.Key -> key
        is LocaleApprovalScope.Domain -> "--domain $domain"
        LocaleApprovalScope.All -> "--all"
    }

private fun approvalSummary(
    target: LocaleTarget,
    scope: LocaleApprovalScope,
    approved: Int,
    diagnostics: Int,
    awaiting: Int,
): LocaleReportLine =
    report(
        "approved",
        "path" to target.displayPath,
        "scope" to scope.description(),
        "count" to approved.toString(),
        "diagnostics" to diagnostics.toString(),
        "awaiting" to awaiting.toString(),
        "command" to "/sc locale check ${target.tag}",
    )

private fun fileFailure(
    path: Path,
    failure: IOException,
): LocaleReportLine =
    if (failure is NoSuchFileException) {
        report("missing-file", "path" to path.toString())
    } else {
        report("file-error", "path" to path.toString(), "reason" to (failure.message ?: failure.javaClass.simpleName))
    }

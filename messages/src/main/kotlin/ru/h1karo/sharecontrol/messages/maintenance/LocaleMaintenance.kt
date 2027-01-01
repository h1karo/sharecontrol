// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.messages.maintenance

import ru.h1karo.sharecontrol.messages.ReferenceTemplate
import ru.h1karo.sharecontrol.messages.catalog.installedCatalogPath
import ru.h1karo.sharecontrol.messages.catalog.properties.CatalogDocument
import ru.h1karo.sharecontrol.messages.catalog.properties.parseInstalledCatalog
import ru.h1karo.sharecontrol.messages.catalog.properties.readInstalledCatalog
import ru.h1karo.sharecontrol.messages.files.publishLocaleFile
import ru.h1karo.sharecontrol.messages.history.LocaleMetadata
import ru.h1karo.sharecontrol.messages.history.LocaleMetadataStore
import ru.h1karo.sharecontrol.messages.history.ReferenceSnapshot
import ru.h1karo.sharecontrol.messages.history.warnHistory
import ru.h1karo.sharecontrol.messages.maintenance.LocaleCatalogSync.syncCatalog
import ru.h1karo.sharecontrol.messages.parseLocaleTag
import ru.h1karo.sharecontrol.messages.toLocaleKey
import java.io.IOException
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.util.logging.Logger

/** Maintains physical translations separately from the active runtime snapshot. */
class LocaleMaintenance internal constructor(
    dataDirectory: Path,
    english: Map<String, ReferenceTemplate>,
    private val metadata: LocaleMetadataStore,
    private val logger: Logger,
) {
    constructor(
        dataDirectory: Path,
        english: Map<String, ReferenceTemplate>,
        logger: Logger,
    ) : this(dataDirectory, english, LocaleMetadataStore(dataDirectory, logger), logger)

    private val directory = dataDirectory.resolve("locales")
    private val reference = ReferenceSnapshot(english)
    private val english: Map<String, ReferenceTemplate>
        get() = reference.templates

    /**
     * Call after successful startup so an unusable plugin never becomes the reference.
     * @throws IOException if the history cannot be read or published
     */
    @Synchronized
    @Throws(IOException::class)
    fun recordStartedReference() {
        val loaded = metadata.read()
        val previous = loaded.findMetadata()
        val next = previous?.alignedWith(reference) ?: LocaleMetadata(reference)
        if (next != previous) {
            metadata.write(loaded, next)
        }
    }

    @Synchronized
    fun check(tag: String): List<LocaleReportLine> =
        withTarget(tag) { target ->
            val document = readInstalledCatalog(target.path)
            val history = historyForCheck()
            val assessment = assessCatalog(document, target.displayPath, english, history.state)

            buildList {
                history.diagnostic?.let(::add)
                addAll(assessment.diagnostics.map(CatalogAssessment.Diagnostic::line))
                addAll(translationReviews(target, assessment, history.state))
                if (size == 0) {
                    add(report("current", "path" to target.displayPath))
                }
            }
        }

    @Synchronized
    fun sync(tag: String): List<LocaleReportLine> =
        withTarget(tag) { target ->
            val original =
                try {
                    readInstalledCatalog(target.path)
                } catch (_: NoSuchFileException) {
                    null
                }
            val document = original ?: parseInstalledCatalog("")
            val updated = syncCatalog(document, english, markStubs = target.language != "en")
            if (updated.source != document.source || original == null) {
                publishLocaleFile(target.path, original?.fileBytes()) { staged ->
                    Files.write(staged, document.fileBytes(updated.source))
                }
            }

            listOf(
                report(
                    "synced",
                    "path" to target.displayPath,
                    "added" to updated.additions.toString(),
                    "annotated" to updated.annotated.toString(),
                    "cleared" to updated.cleared.toString(),
                ),
            )
        }

    @Synchronized
    fun approve(
        tag: String,
        scope: LocaleApprovalScope,
    ): List<LocaleReportLine> =
        withTarget(tag, scope) { target ->
            val document = readInstalledCatalog(target.path)
            val loaded =
                try {
                    metadata.read()
                } catch (failure: IOException) {
                    val assessment = assessCatalog(document, target.displayPath, english, history = null)
                    val error = approvalFailure(failure)
                    return@withTarget approvalReport(target, scope, assessment, approved = 0, error = error)
                }
            approveTranslations(target, scope, document, loaded)
        }

    private fun approvalFailure(failure: IOException): LocaleReportLine {
        logger.warnHistory("Cannot record translation approvals in ${metadata.path}.", failure)
        return fileFailure(metadata.path, failure)
    }

    private fun approveTranslations(
        target: LocaleTarget,
        scope: LocaleApprovalScope,
        document: CatalogDocument,
        loaded: LocaleMetadataStore.Loaded,
    ): List<LocaleReportLine> {
        val state = loaded.findMetadata()?.alignedWith(reference) ?: LocaleMetadata(reference)
        val assessment = assessCatalog(document, target.displayPath, english, state)
        val candidates =
            if (scope is LocaleApprovalScope.Key) setOf(scope.key) else state.reviewKeys(target.normalizedTag)
        val updated = newApprovals(target, scope, candidates, assessment, state)
        if (updated.isNotEmpty()) {
            try {
                metadata.write(loaded, state.copy(approvals = state.approvals + updated))
            } catch (failure: IOException) {
                val error = approvalFailure(failure)
                return approvalReport(target, scope, assessment, approved = 0, error = error)
            }
        }

        return approvalReport(target, scope, assessment, updated.size)
    }

    private fun approvalReport(
        target: LocaleTarget,
        scope: LocaleApprovalScope,
        assessment: CatalogAssessment,
        approved: Int,
        error: LocaleReportLine? = null,
    ): List<LocaleReportLine> {
        val diagnostics = assessment.diagnostics.filter { scope.includes(it.key) }.map { it.line }
        val awaiting = assessment.awaiting.keys.count(scope::includes)
        return buildList {
            addAll(diagnostics)
            if (scope is LocaleApprovalScope.Key && diagnostics.isEmpty()) {
                val key = scope.key
                when {
                    key !in english -> {
                        add(report("unknown", "path" to target.displayPath, "key" to key))
                    }

                    key in assessment.awaiting -> {
                        add(report("cannot-approve-todo", "path" to target.displayPath, "key" to key))
                    }
                }
            }

            val findings = size
            error?.let(::add)
            add(approvalSummary(target, scope, approved, findings, awaiting))
        }
    }

    private fun newApprovals(
        target: LocaleTarget,
        scope: LocaleApprovalScope,
        candidates: Set<String>,
        assessment: CatalogAssessment,
        state: LocaleMetadata,
    ): Map<String, String> =
        buildMap {
            for (key in candidates.sorted()) {
                if (!scope.includes(key)) {
                    continue
                }

                val review = assessment.findReview(target.normalizedTag, key, state)
                if (review != null && review.eligible) {
                    put(review.id, review.fingerprint)
                }
            }
        }

    private fun historyForCheck(): HistoryForCheck {
        val state =
            try {
                metadata.read().findMetadata()?.alignedWith(reference)
            } catch (failure: IOException) {
                val reason = failure.message ?: failure.javaClass.simpleName
                return HistoryForCheck(
                    null,
                    report("history-error", "path" to metadata.path.toString(), "reason" to reason),
                )
            }
        val diagnostic =
            if (state?.previous == null) {
                report("history-gap", "path" to metadata.path.toString())
            } else {
                null
            }
        return HistoryForCheck(state, diagnostic)
    }

    private fun translationReviews(
        target: LocaleTarget,
        assessment: CatalogAssessment,
        history: LocaleMetadata?,
    ): List<LocaleReportLine> =
        buildList {
            if (history != null) {
                for (key in history.reviewKeys(target.normalizedTag).sorted()) {
                    val review = assessment.findReview(target.normalizedTag, key, history) ?: continue
                    val earlier = history.reviewFrom[key]
                    val line =
                        if (earlier == null) {
                            localReviewLine(target, key, review.template, review.translation)
                        } else {
                            reviewLine(target, key, earlier, review.template, review.translation)
                        }
                    add(line)
                }
            }

            for ((key, copied) in assessment.awaiting.toSortedMap()) {
                add(awaitingLine(target, key, copied, english.getValue(key)))
            }
        }

    private fun withTarget(
        tag: String,
        approvalScope: LocaleApprovalScope? = null,
        action: (LocaleTarget) -> List<LocaleReportLine>,
    ): List<LocaleReportLine> {
        val locale = parseLocaleTag(tag) ?: return listOf(report("invalid-tag", "tag" to tag))
        val canonicalTag = locale.toLanguageTag()
        val path = directory.resolve("$canonicalTag.properties")
        var target = LocaleTarget(path, canonicalTag, locale.toLocaleKey(), locale.language)
        return try {
            target = target.copy(path = installedCatalogPath(directory, locale))
            action(target)
        } catch (failure: IOException) {
            val diagnostic = fileFailure(target.path, failure)
            if (approvalScope == null) {
                listOf(diagnostic)
            } else {
                failedApproval(target, approvalScope, diagnostic)
            }
        }
    }

    private data class HistoryForCheck(
        val state: LocaleMetadata?,
        val diagnostic: LocaleReportLine?,
    )
}

private fun LocaleApprovalScope.includes(key: String?): Boolean =
    when (this) {
        is LocaleApprovalScope.Key -> key == this.key
        is LocaleApprovalScope.Domain -> key != null && '.' in key && key.substringBefore('.') == domain
        LocaleApprovalScope.All -> true
    }

private fun LocaleApprovalScope.description(): String =
    when (this) {
        is LocaleApprovalScope.Key -> key
        is LocaleApprovalScope.Domain -> "--domain $domain"
        LocaleApprovalScope.All -> "--all"
    }

private fun failedApproval(
    target: LocaleTarget,
    scope: LocaleApprovalScope,
    diagnostic: LocaleReportLine,
): List<LocaleReportLine> {
    val summary = approvalSummary(target, scope, approved = 0, diagnostics = 1, awaiting = 0)
    return listOf(diagnostic, summary)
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

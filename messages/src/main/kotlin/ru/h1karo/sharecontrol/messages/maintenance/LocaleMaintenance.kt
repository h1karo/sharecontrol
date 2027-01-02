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
import ru.h1karo.sharecontrol.messages.maintenance.LocaleResult.Approval
import ru.h1karo.sharecontrol.messages.maintenance.LocaleResult.Checked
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

    /** @throws LocaleMaintenanceException if catalog discovery or reading fails. History errors remain advisory. */
    @Synchronized
    @Throws(LocaleMaintenanceException::class)
    fun check(tag: String): LocaleResult =
        withTarget(tag) { target ->
            val document = readInstalledCatalog(target.path)
            val history =
                try {
                    metadata.read().findMetadata()?.alignedWith(reference)
                } catch (failure: IOException) {
                    return@withTarget checked(target, document, null, failure)
                }
            checked(target, document, history)
        }

    private fun checked(
        target: LocaleTarget,
        document: CatalogDocument,
        history: LocaleMetadata?,
        error: IOException? = null,
    ): Checked {
        val assessment = assessCatalog(document, english, history)
        val reviews = mutableMapOf<String, Checked.Review>()
        if (history != null) {
            for (key in history.reviewKeys(target.normalizedTag)) {
                val review = assessment.findReview(target.normalizedTag, key, history) ?: continue
                reviews[key] = Checked.Review(history.reviewFrom[key], review.template, review.translation)
            }
        }

        val pending = assessment.awaiting.mapValues { (key, copied) -> Checked.Pending(copied, english.getValue(key)) }
        val status =
            when {
                error != null -> Checked.History.Unreadable(metadata.path, error)
                history?.previous == null -> Checked.History.Gap(metadata.path)
                else -> Checked.History.Available
            }
        return Checked(target, status, assessment.diagnostics, reviews, pending)
    }

    /** @throws LocaleMaintenanceException if the selected file cannot be read, safely edited or published. */
    @Synchronized
    @Throws(LocaleMaintenanceException::class)
    fun sync(tag: String): LocaleResult =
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

            LocaleResult.Synced(target, updated.additions, updated.annotated, updated.cleared)
        }

    /** @throws LocaleMaintenanceException with zero approvals and any findings if catalog or history I/O fails. */
    @Synchronized
    @Throws(LocaleMaintenanceException::class)
    fun approve(
        tag: String,
        scope: LocaleApprovalScope,
    ): LocaleResult =
        withTarget(tag, scope) { target ->
            val document = readInstalledCatalog(target.path)
            val loaded =
                try {
                    metadata.read()
                } catch (failure: IOException) {
                    val assessment = assessCatalog(document, english, history = null)
                    throw approvalFailure(target, scope, assessment, failure)
                }
            val state = loaded.findMetadata()?.alignedWith(reference) ?: LocaleMetadata(reference)
            val assessment = assessCatalog(document, english, state)
            val updated = newApprovals(target, scope, assessment, state)
            if (updated.isNotEmpty()) {
                try {
                    metadata.write(loaded, state.copy(approvals = state.approvals + updated))
                } catch (failure: IOException) {
                    throw approvalFailure(target, scope, assessment, failure)
                }
            }

            assessment.approval(target, scope, updated.size)
        }

    private fun approvalFailure(
        target: LocaleTarget,
        scope: LocaleApprovalScope,
        assessment: CatalogAssessment,
        failure: IOException,
    ): LocaleMaintenanceException {
        logger.warnHistory("Cannot record translation approvals in ${metadata.path}.", failure)
        return LocaleMaintenanceException(metadata.path, failure, assessment.approval(target, scope, approved = 0))
    }

    private fun CatalogAssessment.approval(
        target: LocaleTarget,
        scope: LocaleApprovalScope,
        approved: Int,
    ): Approval = Approval(target, scope, findings(scope), awaiting.keys.count(scope::includes), approved)

    private fun newApprovals(
        target: LocaleTarget,
        scope: LocaleApprovalScope,
        assessment: CatalogAssessment,
        state: LocaleMetadata,
    ): Map<String, String> =
        buildMap {
            val candidates =
                if (scope is LocaleApprovalScope.Key) setOf(scope.key) else state.reviewKeys(target.normalizedTag)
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

    private fun withTarget(
        tag: String,
        approvalScope: LocaleApprovalScope? = null,
        action: (LocaleTarget) -> LocaleResult,
    ): LocaleResult {
        val locale = parseLocaleTag(tag) ?: return LocaleResult.InvalidTag(tag)
        val canonicalTag = locale.toLanguageTag()
        val path = directory.resolve("$canonicalTag.properties")
        var target = LocaleTarget(path, canonicalTag, locale.toLocaleKey(), locale.language)
        return try {
            target = target.copy(path = installedCatalogPath(directory, locale))
            action(target)
        } catch (failure: IOException) {
            val partial =
                approvalScope?.let {
                    Approval(target, it, emptyList(), awaiting = 0, approved = 0, catalogUnavailable = true)
                }
            throw LocaleMaintenanceException(target.path, failure, partial)
        }
    }
}

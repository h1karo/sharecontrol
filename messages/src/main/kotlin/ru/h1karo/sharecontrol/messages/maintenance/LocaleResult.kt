// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.messages.maintenance

import ru.h1karo.sharecontrol.messages.ReferenceTemplate
import java.io.IOException
import java.nio.file.Path

sealed class LocaleResult {
    internal class InvalidTag(
        val tag: String,
    ) : LocaleResult()

    internal class Checked(
        val target: LocaleTarget,
        val history: History,
        val diagnostics: List<CatalogAssessment.Diagnostic>,
        val reviews: Map<String, Review>,
        val awaiting: Map<String, Pending>,
    ) : LocaleResult() {
        sealed interface History {
            data object Available : History

            class Gap(
                val path: Path,
            ) : History

            class Unreadable(
                val path: Path,
                val cause: IOException,
            ) : History
        }

        class Review(
            val earlier: ReferenceTemplate?,
            val template: ReferenceTemplate,
            val translation: String,
        )

        class Pending(
            val copied: String,
            val current: ReferenceTemplate,
        )
    }

    internal class Synced(
        val target: LocaleTarget,
        val additions: Int,
        val annotated: Int,
        val cleared: Int,
    ) : LocaleResult()

    internal class Approval(
        val target: LocaleTarget,
        val scope: LocaleApprovalScope,
        val diagnostics: List<CatalogAssessment.Diagnostic>,
        val awaiting: Int,
        val approved: Int,
        val catalogUnavailable: Boolean = false,
    ) : LocaleResult()

    class Failure internal constructor(
        val path: Path,
        override val cause: IOException,
        internal val partial: Approval? = null,
    ) : Exception("Locale operation failed for $path", cause)
}

// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.messages.maintenance

import ru.h1karo.sharecontrol.messages.ReferenceTemplate
import ru.h1karo.sharecontrol.messages.history.localeFingerprint

internal fun approvalFingerprint(
    id: String,
    template: ReferenceTemplate,
    translation: String,
): String = localeFingerprint(listOf(id, template.text, template.parameters.sorted().joinToString(","), translation))

internal fun reviewLine(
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

internal fun localReviewLine(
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

internal fun awaitingLine(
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

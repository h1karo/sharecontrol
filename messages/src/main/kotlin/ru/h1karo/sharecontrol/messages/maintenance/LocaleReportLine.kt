// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.messages.maintenance

data class LocaleReportLine(
    val key: String,
    val arguments: Map<String, String>,
)

internal fun report(
    key: String,
    vararg arguments: Pair<String, String>,
): LocaleReportLine = LocaleReportLine(key, mapOf(*arguments))

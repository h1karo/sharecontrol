// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.messages.maintenance.report

import java.util.Collections
import java.util.Objects

class LocaleReportLine(
    val key: String,
    arguments: Map<String, String>,
) {
    val arguments: Map<String, String> = Collections.unmodifiableMap(LinkedHashMap(arguments))

    fun copy(
        key: String = this.key,
        arguments: Map<String, String> = this.arguments,
    ): LocaleReportLine = LocaleReportLine(key, arguments)

    override fun equals(other: Any?): Boolean {
        if (other !is LocaleReportLine) {
            return false
        }

        return key == other.key && arguments == other.arguments
    }

    override fun hashCode(): Int = Objects.hash(key, arguments)

    override fun toString(): String = "LocaleReportLine(key=$key, arguments=$arguments)"
}

internal fun report(
    key: String,
    vararg arguments: Pair<String, String>,
): LocaleReportLine = LocaleReportLine(key, mapOf(*arguments))

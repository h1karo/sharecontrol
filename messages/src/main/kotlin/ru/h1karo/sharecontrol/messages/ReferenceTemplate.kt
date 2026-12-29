// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.messages

import java.util.Collections

class ReferenceTemplate(
    val text: String,
    parameters: Set<String>,
) {
    val parameters: Set<String> = Collections.unmodifiableSet(LinkedHashSet(parameters))

    override fun equals(other: Any?): Boolean {
        if (other !is ReferenceTemplate) {
            return false
        }

        return text == other.text && parameters == other.parameters
    }

    override fun hashCode(): Int = 31 * text.hashCode() + parameters.hashCode()

    fun problem(value: String): String? {
        if (!hasTemplateContent(value)) {
            return "has no content"
        }

        val actual = argumentNames(value)
        return if (actual == parameters) {
            null
        } else {
            "has mismatched arguments (expected=${parameters.sorted()}, actual=${actual.sorted()}, " +
                "missing=${(parameters - actual).sorted()}, extra=${(actual - parameters).sorted()})"
        }
    }
}

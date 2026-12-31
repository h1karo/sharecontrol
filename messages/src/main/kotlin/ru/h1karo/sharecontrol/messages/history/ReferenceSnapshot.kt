// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.messages.history

import ru.h1karo.sharecontrol.messages.ReferenceTemplate
import java.util.Collections

internal class ReferenceSnapshot(
    templates: Map<String, ReferenceTemplate>,
) {
    val templates: Map<String, ReferenceTemplate> = Collections.unmodifiableMap(LinkedHashMap(templates))
    val identity: String =
        localeFingerprint(
            this.templates
                .toSortedMap()
                .flatMap { (key, template) ->
                    listOf(key, template.text, template.parameters.sorted().joinToString(","))
                },
        )

    override fun equals(other: Any?): Boolean = other is ReferenceSnapshot && templates == other.templates

    override fun hashCode(): Int = templates.hashCode()
}

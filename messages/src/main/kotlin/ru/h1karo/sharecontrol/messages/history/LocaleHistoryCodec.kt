// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.messages.history

import ru.h1karo.sharecontrol.messages.ReferenceTemplate
import ru.h1karo.sharecontrol.messages.argumentNames
import ru.h1karo.sharecontrol.messages.catalog.properties.catalogProperty
import ru.h1karo.sharecontrol.messages.catalog.properties.readCatalogProperties
import java.nio.charset.CharacterCodingException

internal object LocaleHistoryCodec {
    private val approvalDigest = Regex("[0-9a-f]{64}")

    fun encode(history: LocaleMetadata): String =
        buildMap {
            put("version", "1")
            putSnapshot("current", history.current)
            history.previous?.let { putSnapshot("previous", it) }
            putTemplates("review", history.reviewFrom)
            putTemplates("removed", history.removed)
            history.approvals.forEach { (key, fingerprint) -> put("approval.$key", fingerprint) }
        }.toSortedMap().entries.joinToString("\n", postfix = "\n") { (key, value) ->
            catalogProperty(key, value)
        }

    private fun MutableMap<String, String>.putSnapshot(
        prefix: String,
        snapshot: ReferenceSnapshot,
    ) {
        put("$prefix.id", snapshot.identity)
        putTemplates(prefix, snapshot.templates)
    }

    private fun MutableMap<String, String>.putTemplates(
        prefix: String,
        templates: Map<String, ReferenceTemplate>,
    ) {
        templates.forEach { (key, template) ->
            put("$prefix.text.$key", template.text)
            put("$prefix.parameters.$key", template.parameters.sorted().joinToString(","))
        }
    }

    fun decode(bytes: ByteArray): LocaleMetadata {
        val values = readProperties(bytes)
        require(values["version"] == "1") { "Unsupported locale history version" }
        val current = requireNotNull(values.snapshot("current")) { "Missing current reference identity" }
        val previous = values.snapshot("previous")
        val review = values.templates("review")
        val removed = values.templates("removed")
        if (previous == null) {
            require(review.isEmpty() && removed.isEmpty()) { "Missing previous reference for reviews or removals" }
        }

        require(current.templates.keys.containsAll(review.keys)) { "Review refers to a missing current key" }
        require(removed.keys.none { it in current.templates }) { "Removed key is still in the current reference" }
        return LocaleMetadata(
            current = current,
            previous = previous,
            reviewFrom = review,
            removed = removed,
            approvals = values.approvals(),
        )
    }

    private fun Map<String, String>.approvals(): Map<String, String> =
        filterKeys { it.startsWith("approval.") }
            .mapKeys { (key, fingerprint) ->
                val id = key.removePrefix("approval.")
                val locale = id.substringBefore('.')
                val fullKey = id.substringAfter('.', "")
                require(locale.isNotEmpty() && fullKey.isNotEmpty()) { "Incomplete locale approval identifier" }
                require(approvalDigest.matches(fingerprint)) { "Invalid locale approval fingerprint" }
                id
            }

    private fun readProperties(bytes: ByteArray): Map<String, String> =
        try {
            readCatalogProperties("locale-history.properties", bytes.inputStream())
        } catch (failure: IllegalArgumentException) {
            // Parser messages can include arbitrary keys from the file.
            val reason =
                when (failure.cause) {
                    is CharacterCodingException -> "Invalid UTF-8 in locale history"
                    is IllegalArgumentException -> "Malformed escape in locale history"
                    else -> "Invalid or duplicate locale history key"
                }
            throw IllegalArgumentException(reason, failure)
        }

    private fun Map<String, String>.snapshot(prefix: String): ReferenceSnapshot? {
        val identity = this["$prefix.id"]
        val templates = templates(prefix)
        if (identity == null) {
            require(templates.isEmpty()) { "Missing reference identity" }
            return null
        }

        val snapshot = ReferenceSnapshot(templates)
        require(snapshot.identity == identity) { "Invalid locale history reference identity" }
        return snapshot
    }

    private fun Map<String, String>.templates(prefix: String): Map<String, ReferenceTemplate> {
        val parameterCount = keys.count { it.startsWith("$prefix.parameters.") }
        val text = filterKeys { it.startsWith("$prefix.text.") }
        require(text.size == parameterCount) { "Inconsistent history template fields" }
        return text
            .mapKeys { it.key.removePrefix("$prefix.text.") }
            .mapValues { (key, template) ->
                val names = requireNotNull(this["$prefix.parameters.$key"]) { "Missing reference parameters" }
                val parameters = names.split(',').filter(String::isNotEmpty).toSet()
                require(parameters == argumentNames(template)) { "Invalid reference parameters" }
                ReferenceTemplate(template, parameters)
            }
    }
}

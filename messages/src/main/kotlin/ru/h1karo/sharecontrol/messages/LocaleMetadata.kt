// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.messages

import java.nio.file.Path

internal class LocaleMetadataStore(
    dataDirectory: Path,
) {
    val path: Path = dataDirectory.resolve("locale-history.properties")

    fun read(): LoadedLocaleMetadata {
        val bytes = readLocaleFile(path) ?: return LoadedLocaleMetadata(null, null)
        val metadata =
            try {
                LocaleMetadata.decode(readCatalogProperties(path.toString(), bytes.inputStream()))
            } catch (_: IllegalArgumentException) {
                null
            }
        return LoadedLocaleMetadata(bytes, metadata)
    }

    fun write(
        loaded: LoadedLocaleMetadata,
        metadata: LocaleMetadata,
    ) {
        publishLocaleFile(path, loaded.bytes, metadata.encode())
    }
}

internal data class LoadedLocaleMetadata(
    val bytes: ByteArray?,
    val metadata: LocaleMetadata?,
)

internal data class ReferenceSnapshot(
    val templates: Map<String, ReferenceTemplate>,
) {
    val identity: String =
        localeFingerprint(
            templates
                .toSortedMap()
                .flatMap { (key, template) ->
                    listOf(key, template.text, template.parameters.sorted().joinToString(","))
                },
        )
}

internal data class LocaleMetadata(
    val current: ReferenceSnapshot,
    val previous: ReferenceSnapshot? = null,
    val reviewFrom: Map<String, ReferenceTemplate> = emptyMap(),
    val removed: Map<String, ReferenceTemplate> = emptyMap(),
    val approvals: Map<String, String> = emptyMap(),
) {
    fun reviewKeys(locale: String): Set<String> {
        val prefix = "$locale."
        return approvals.keys
            .filter { it.startsWith(prefix) }
            .mapTo(reviewFrom.keys.toMutableSet()) { it.removePrefix(prefix) }
    }

    fun rotate(next: ReferenceSnapshot): LocaleMetadata {
        val before = current.templates
        val after = next.templates
        val changedKeys = (before.keys + after.keys).filterTo(mutableSetOf()) { before[it] != after[it] }
        val nextReviewFrom = reviewFrom.filterKeys { it in after }.toMutableMap()
        for (key in changedKeys.intersect(after.keys)) {
            val earlier = before[key] ?: removed[key]
            if (earlier != null) {
                nextReviewFrom[key] = earlier
            }
        }

        return LocaleMetadata(
            current = next,
            previous = current,
            reviewFrom = nextReviewFrom,
            removed = (removed + before.filterKeys { it !in after }).filterKeys { it !in after },
            approvals = approvals.filterKeys { it.substringAfter('.') !in changedKeys },
        )
    }

    fun encode(): String =
        buildMap {
            put("version", "1")
            putSnapshot("current", current)
            previous?.let { putSnapshot("previous", it) }
            putTemplates("review", reviewFrom)
            putTemplates("removed", removed)
            approvals.forEach { (key, fingerprint) -> put("approval.$key", fingerprint) }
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

    companion object {
        fun decode(values: Map<String, String>): LocaleMetadata {
            require(values["version"] == "1") { "Unsupported locale history version" }
            return LocaleMetadata(
                current = requireNotNull(values.snapshot("current")),
                previous = values.snapshot("previous"),
                reviewFrom = values.templates("review"),
                removed = values.templates("removed"),
                approvals =
                    values
                        .filterKeys { it.startsWith("approval.") }
                        .mapKeys { it.key.removePrefix("approval.") },
            )
        }

        private fun Map<String, String>.snapshot(prefix: String): ReferenceSnapshot? {
            val identity = this["$prefix.id"] ?: return null
            val snapshot = ReferenceSnapshot(templates(prefix))
            require(snapshot.identity == identity) { "Invalid locale history reference identity" }
            return snapshot
        }

        private fun Map<String, String>.templates(prefix: String): Map<String, ReferenceTemplate> =
            filterKeys { it.startsWith("$prefix.text.") }
                .mapKeys { it.key.removePrefix("$prefix.text.") }
                .mapValues { (key, template) ->
                    val names = requireNotNull(this["$prefix.parameters.$key"])
                    val parameters = names.split(',').filter(String::isNotEmpty).toSet()
                    require(parameters == argumentNames(template)) { "Invalid reference parameters for '$key'" }
                    ReferenceTemplate(template, parameters)
                }
    }
}

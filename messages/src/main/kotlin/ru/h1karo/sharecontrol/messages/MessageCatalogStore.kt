// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.messages

import java.io.IOException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.Path
import java.util.Collections

/** Validates the packaged English reference and builds candidates without publishing them. */
class MessageCatalogStore internal constructor(
    private val domains: Set<MessageDomain>,
) {
    private val bundled by lazy(::loadBundled)

    fun reference(): Map<String, ReferenceTemplate> = bundled.reference

    fun loadPackaged(locales: LocaleSettings): MessageCatalogSnapshot =
        MessageCatalogSnapshot(bundled.reference, bundled.catalogs, locales, Path.of("config.yml"), emptyList())

    fun loadInstalled(
        dataDirectory: Path,
        locales: LocaleSettings,
        exportShipped: Boolean,
    ): MessageCatalogSnapshot {
        val reference = bundled.reference
        val directory = dataDirectory.resolve("locales")
        val diagnostics = mutableListOf<CatalogDiagnostic>()
        val failedExports =
            if (exportShipped) {
                Files.createDirectories(directory)
                exportMissing(directory, diagnostics)
            } else {
                emptyMap()
            }

        val installed =
            installedCatalogPaths(directory).mapValues { (locale, paths) ->
                val path = paths.first()
                for (other in paths.drop(1)) {
                    diagnostics.add(CatalogDiagnostic(locale, other, null, "Duplicate locale filename. Using '$path'."))
                }

                loadInstalledFile(locale, path, reference, diagnostics)
            }
        val configPath = dataDirectory.resolve("config.yml")
        // A file discovered after export always takes precedence, even if it is empty or invalid.
        return MessageCatalogSnapshot(reference, failedExports + installed, locales, configPath, diagnostics.distinct())
    }

    private fun exportMissing(
        directory: Path,
        diagnostics: MutableList<CatalogDiagnostic>,
    ): Map<String, Map<String, String>> {
        val installed = installedCatalogPaths(directory)
        val failed = mutableMapOf<String, Map<String, String>>()
        for ((locale, templates) in bundled.catalogs) {
            if (locale in installed) {
                continue
            }

            val tag = checkNotNull(parseLocaleTag(locale)).toLanguageTag()
            val path = directory.resolve("$tag.properties")
            val source =
                bundled.reference.entries.joinToString("\n", postfix = "\n") { (key, english) ->
                    catalogProperty(key, templates[key] ?: english.text)
                }
            try {
                publishLocaleFile(path, original = null, updated = source)
            } catch (_: FileAlreadyExistsException) {
                // A file appeared after discovery. Its bytes belong to the owner.
            } catch (failure: IOException) {
                failed[locale] = templates
                val reason =
                    "Cannot export shipped catalog. ${failure.message.orEmpty()} " +
                        "Using the packaged catalog if the file is absent. " +
                        "Check write access and hard-link support, or copy this catalog from " +
                        "a working installation of the same version."
                diagnostics.add(CatalogDiagnostic(locale, path, null, reason))
            }
        }
        return failed
    }

    private fun loadBundled(): BundledCatalogs {
        val duplicateDomains = domains.groupBy(MessageDomain::name).filterValues { it.size > 1 }.keys
        require(duplicateDomains.isEmpty()) { "Duplicate message domains: ${duplicateDomains.sorted()}" }

        val reference = linkedMapOf<String, ReferenceTemplate>()
        val translations = sortedMapOf<String, MutableMap<String, String>>()
        for (domain in domains.sortedBy(MessageDomain::name)) {
            val english = checkNotNull(loadCatalog(domain, "en", requireAllKeys = true))
            for ((key, text) in english.toSortedMap()) {
                val fullKey = "${domain.name}.$key"
                val template = ReferenceTemplate(text, domain.expectedArguments.getValue(key))
                val previous = reference.putIfAbsent(fullKey, template)
                require(previous == null) { "Duplicate packaged message key '$fullKey'" }
            }

            translations.append("en", domain.name, english)
            val russian = loadCatalog(domain, "ru", requireAllKeys = true, optional = true)
            if (russian != null) {
                translations.append("ru", domain.name, russian)
            }

            for ((locale, resource) in domain.regionalLocaleResources) {
                val regional = checkNotNull(loadCatalog(domain, resource, requireAllKeys = false))
                translations.append(locale, domain.name, regional)
            }
        }

        return BundledCatalogs(Collections.unmodifiableMap(reference), translations)
    }

    private fun loadCatalog(
        domain: MessageDomain,
        locale: String,
        requireAllKeys: Boolean,
        optional: Boolean = false,
    ): Map<String, String>? {
        val path = "messages/${domain.name}/$locale.properties"
        val stream = domain.resourceOwner.classLoader.getResourceAsStream(path)
        if (stream == null) {
            if (optional) {
                return null
            }

            error("Missing message catalog '$path'")
        }

        val properties = readCatalogProperties(path, stream)
        if (requireAllKeys) {
            val missing = domain.requiredKeys - properties.keys
            require(missing.isEmpty()) { "Catalog '$path' is missing keys ${missing.sorted()}" }
        }

        for ((key, template) in properties) {
            val expected = requireNotNull(domain.expectedArguments[key]) { "Catalog '$path' has undeclared key '$key'" }
            val problem = ReferenceTemplate(template, expected).problem(template)
            require(problem == null) { "Catalog '$path' key '$key' $problem" }
        }

        return properties
    }

    private data class BundledCatalogs(
        val reference: Map<String, ReferenceTemplate>,
        val catalogs: Map<String, Map<String, String>>,
    )
}

private fun MutableMap<String, MutableMap<String, String>>.append(
    locale: String,
    domain: String,
    entries: Map<String, String>,
) {
    val catalog = getOrPut(locale) { linkedMapOf() }
    for ((key, template) in entries.toSortedMap()) {
        catalog["$domain.$key"] = template
    }
}

private fun loadInstalledFile(
    locale: String,
    path: Path,
    reference: Map<String, ReferenceTemplate>,
    diagnostics: MutableList<CatalogDiagnostic>,
): Map<String, String> {
    val document =
        try {
            readInstalledCatalog(path)
        } catch (failure: IOException) {
            val reason = "Cannot read catalog as UTF-8. Using packaged English. ${failure.message.orEmpty()}"
            diagnostics.add(CatalogDiagnostic(locale, path, null, reason))
            return emptyMap()
        }

    val entries = document.entries.groupBy(CatalogEntry::key)
    val malformed = entries[null].orEmpty().mapNotNull(CatalogEntry::problem).distinct()
    for (reason in malformed) {
        diagnostics.add(CatalogDiagnostic(locale, path, null, reason))
    }

    return buildMap {
        for ((key, matches) in entries) {
            if (key == null) {
                continue
            }

            val expected = reference[key]
            val problems = matches.translationProblems(expected)
            if (matches.size > 1) {
                diagnostics.add(CatalogDiagnostic(locale, path, key, "Duplicate full key"))
            }

            if (expected == null) {
                diagnostics.add(CatalogDiagnostic(locale, path, key, "This message does not exist in this version."))
            }

            for (reason in problems) {
                diagnostics.add(CatalogDiagnostic(locale, path, key, reason))
            }

            if (matches.size == 1 && expected != null && problems.isEmpty()) {
                put(key, checkNotNull(matches.single().value))
            }
        }

        for (key in reference.keys - entries.keys) {
            diagnostics.add(CatalogDiagnostic(locale, path, key, "Missing full key"))
        }
    }
}

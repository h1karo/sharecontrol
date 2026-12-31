// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.messages.catalog

import ru.h1karo.sharecontrol.messages.MessageDomain
import ru.h1karo.sharecontrol.messages.ReferenceTemplate
import ru.h1karo.sharecontrol.messages.catalog.properties.readCatalogProperties
import java.util.Collections

internal class BundledCatalogReader(
    domains: Set<MessageDomain>,
) {
    private val domains = domains.toSet()

    fun read(): BundledCatalogs {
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

    data class BundledCatalogs(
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

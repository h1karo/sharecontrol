// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.messages

import java.util.Locale

internal class MessageCatalogStore(
    private val domains: Set<MessageDomain>,
) {
    private var catalogs: Map<String, Map<String, Map<String, String>>>? = null

    @Synchronized
    fun loadAndValidate() {
        check(catalogs == null) { "Message catalogs have already been loaded" }

        val duplicateDomains = domains.groupBy(MessageDomain::name).filterValues { it.size > 1 }.keys
        require(duplicateDomains.isEmpty()) { "Duplicate message domains: ${duplicateDomains.sorted()}" }

        val loaded =
            domains.associate { domain ->
                val baseCatalogs = SUPPORTED_LOCALES.associateWith { locale -> loadCatalog(domain, locale) }
                val regionalCatalogs =
                    domain.regionalLocaleResources.mapValues { (_, resourceLocale) ->
                        loadCatalog(domain, resourceLocale, requireAllKeys = false)
                    }
                domain.name to (baseCatalogs + regionalCatalogs)
            }
        catalogs = loaded
    }

    fun template(
        domain: String,
        key: String,
        recipientLocale: Locale,
        serverLocale: Locale,
    ): String {
        val readyCatalogs = checkNotNull(catalogs) { "Message catalogs have not been loaded" }
        val domainCatalogs = readyCatalogs[domain] ?: error("Unknown message domain '$domain'")
        val locales = localeFallback(recipientLocale, serverLocale)

        for (locale in locales) {
            val value = domainCatalogs[locale]?.get(key)
            if (value != null) {
                return value
            }
        }

        error("Missing message key '$domain.$key' for locales ${locales.joinToString()}")
    }

    private fun loadCatalog(
        domain: MessageDomain,
        locale: String,
        requireAllKeys: Boolean = true,
    ): Map<String, String> {
        val path = "messages/${domain.name}/$locale.properties"
        val stream =
            domain.resourceOwner.classLoader.getResourceAsStream(path)
                ?: error("Missing message catalog '$path'")
        val properties = readCatalogProperties(path, stream)

        if (requireAllKeys) {
            val missing = domain.requiredKeys - properties.keys
            require(missing.isEmpty()) { "Catalog '$path' is missing keys ${missing.sorted()}" }
        }

        for ((key, template) in properties) {
            val expected = requireNotNull(domain.expectedArguments[key]) { "Catalog '$path' has undeclared key '$key'" }
            require(hasTemplateContent(template)) { "Catalog '$path' key '$key' has no content" }
            val actual = argumentNames(template)
            require(actual == expected) {
                "Catalog '$path' key '$key' has mismatched arguments " +
                    "(expected=${expected.sorted()}, actual=${actual.sorted()})"
            }
        }

        return properties
    }

    private fun localeFallback(
        recipient: Locale,
        server: Locale,
    ): List<String> =
        buildList {
            addLocale(recipient)
            addLocaleBase(recipient)
            addLocale(server)
            addLocaleBase(server)
            add("en")
        }.distinct()

    private fun MutableList<String>.addLocale(locale: Locale) {
        add(locale.toLocaleKey())
    }

    private fun MutableList<String>.addLocaleBase(locale: Locale) {
        if (locale.language.isNotEmpty()) {
            add(locale.language.lowercase(Locale.ROOT))
        }
    }

    private companion object {
        val SUPPORTED_LOCALES = listOf("en", "ru")
    }
}

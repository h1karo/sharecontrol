// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.messages

import java.io.IOException
import java.io.InputStreamReader
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.Properties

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
                    domain.regionalLocales.associate { locale ->
                        locale.toLocaleKey() to loadCatalog(domain, locale, requireAllKeys = false)
                    }
                val domainCatalogs = baseCatalogs + regionalCatalogs
                validateLocales(domain, domainCatalogs)
                domain.name to domainCatalogs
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
        val properties = DuplicateCheckingProperties(path)

        try {
            stream.use { input ->
                val decoder =
                    StandardCharsets.UTF_8
                        .newDecoder()
                        .onMalformedInput(CodingErrorAction.REPORT)
                        .onUnmappableCharacter(CodingErrorAction.REPORT)
                InputStreamReader(input, decoder).use { reader -> properties.load(reader) }
            }
        } catch (failure: IOException) {
            throw IllegalArgumentException("Failed to load catalog '$path': ${failure.message}", failure)
        } catch (failure: IllegalArgumentException) {
            throw IllegalArgumentException("Failed to load catalog '$path': ${failure.message}", failure)
        }

        if (requireAllKeys) {
            val missing = domain.requiredKeys - properties.stringPropertyNames()
            require(missing.isEmpty()) { "Catalog '$path' is missing keys ${missing.sorted()}" }
        }

        return properties.stringPropertyNames().associateWith(properties::getProperty)
    }

    private fun validateLocales(
        domain: MessageDomain,
        domainCatalogs: Map<String, Map<String, String>>,
    ) {
        val english = checkNotNull(domainCatalogs["en"])
        val russian = checkNotNull(domainCatalogs["ru"])
        validateMatchingKeys(domain.name, english, russian)

        for (locale in domain.regionalLocales) {
            val regional = checkNotNull(domainCatalogs[locale.toLocaleKey()])
            for ((key, template) in regional) {
                val baseTemplate =
                    when (locale.substringBefore('-').lowercase(Locale.ROOT)) {
                        "en" -> english[key]
                        "ru" -> russian[key]
                        else -> null
                    }
                requireNotNull(baseTemplate) {
                    "Catalog 'messages/${domain.name}/$locale.properties' key '$key' has no base translation"
                }
                val baseArguments = argumentNames(baseTemplate)
                val regionalArguments = argumentNames(template)
                require(baseArguments == regionalArguments) {
                    "Catalog 'messages/${domain.name}/$locale.properties' key '$key' has mismatched arguments " +
                        "(base=${baseArguments.sorted()}, regional=${regionalArguments.sorted()})"
                }
            }
        }
    }

    private fun validateMatchingKeys(
        domain: String,
        english: Map<String, String>,
        russian: Map<String, String>,
    ) {
        val allKeys = english.keys + russian.keys

        for (key in allKeys) {
            val englishTemplate = english[key]
            val russianTemplate = russian[key]
            require(englishTemplate != null && russianTemplate != null) {
                "Catalogs for domain '$domain' must both define key '$key' " +
                    "(messages/$domain/en.properties, messages/$domain/ru.properties)"
            }

            val englishArguments = argumentNames(englishTemplate)
            val russianArguments = argumentNames(russianTemplate)
            require(englishArguments == russianArguments) {
                "Catalogs for domain '$domain' key '$key' have mismatched arguments " +
                    "(en=${englishArguments.sorted()}, ru=${russianArguments.sorted()}; " +
                    "messages/$domain/en.properties, messages/$domain/ru.properties)"
            }
        }
    }

    private fun String.toLocaleKey(): String = lowercase(Locale.ROOT)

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
        add(locale.toLanguageTag().lowercase(Locale.ROOT))
    }

    private fun MutableList<String>.addLocaleBase(locale: Locale) {
        if (locale.language.isNotEmpty()) {
            add(locale.language.lowercase(Locale.ROOT))
        }
    }

    private class DuplicateCheckingProperties(
        private val path: String,
    ) : Properties() {
        override fun put(
            key: Any,
            value: Any,
        ): Any? {
            require(!containsKey(key)) { "Catalog '$path' contains duplicate key '$key'" }
            return super.put(key, value)
        }
    }

    private companion object {
        val SUPPORTED_LOCALES = listOf("en", "ru")
    }
}

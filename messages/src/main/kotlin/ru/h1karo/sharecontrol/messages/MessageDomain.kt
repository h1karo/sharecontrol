// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.messages

import java.util.Collections
import java.util.IllformedLocaleException
import java.util.Locale

/** Describes catalog resources owned by one feature. Registration performs no resource I/O. */
class MessageDomain(
    val name: String,
    val resourceOwner: Class<*>,
    expectedArguments: Map<String, Set<String>>,
    regionalLocales: Set<String> = emptySet(),
) {
    val regionalLocales: Set<String> = Collections.unmodifiableSet(LinkedHashSet(regionalLocales))
    val expectedArguments: Map<String, Set<String>> =
        Collections.unmodifiableMap(
            expectedArguments.mapValues { (_, names) -> Collections.unmodifiableSet(names.toSet()) },
        )
    internal val regionalLocaleResources: Map<String, String>

    init {
        require(name.matches(Regex("[a-z][a-z0-9-]*"))) {
            "Message domain '$name' must be a lowercase identifier"
        }
        require(this.expectedArguments.isNotEmpty()) {
            "Message domain '$name' must declare message keys and arguments"
        }

        val regionalResources = LinkedHashMap<String, String>()
        for (resourceLocale in this.regionalLocales) {
            val localeKey = regionalLocaleKey(resourceLocale)
            val previous = regionalResources.putIfAbsent(localeKey, resourceLocale)
            require(previous == null) {
                "Message domain '$name' lists duplicate regional locales '$previous' and '$resourceLocale'"
            }
        }

        regionalLocaleResources = Collections.unmodifiableMap(regionalResources)
    }

    private fun regionalLocaleKey(resourceLocale: String): String {
        val locale =
            try {
                Locale.Builder().setLanguageTag(resourceLocale).build()
            } catch (failure: IllformedLocaleException) {
                throw IllegalArgumentException(
                    "Message domain '$name' has invalid regional locale '$resourceLocale'",
                    failure,
                )
            }
        val language = locale.language.lowercase(Locale.ROOT)
        require(language in BASE_LOCALES) {
            "Message domain '$name' has invalid regional locale '$resourceLocale'"
        }

        val localeKey = locale.toLocaleKey()
        require(localeKey !in BASE_LOCALES) {
            "Message domain '$name' lists a base locale as a regional override"
        }

        return localeKey
    }

    val requiredKeys: Set<String>
        get() = expectedArguments.keys

    private companion object {
        val BASE_LOCALES = setOf("en", "ru")
    }
}

internal fun Locale.toLocaleKey(): String = toLanguageTag().lowercase(Locale.ROOT)

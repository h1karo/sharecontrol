// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.messages

/** Describes catalog resources owned by one feature. Registration performs no resource I/O. */
class MessageDomain(
    val name: String,
    val resourceOwner: Class<*>,
    val requiredKeys: Set<String>,
    val regionalLocales: Set<String> = emptySet(),
) {
    init {
        require(name.matches(Regex("[a-z][a-z0-9-]*"))) {
            "Message domain '$name' must be a lowercase identifier"
        }
        require(requiredKeys.isNotEmpty()) { "Message domain '$name' must declare required keys" }
        require(regionalLocales.none { it.lowercase(java.util.Locale.ROOT) in BASE_LOCALES }) {
            "Message domain '$name' lists a base locale as a regional override"
        }
        require(
            regionalLocales.all {
                LOCALE_TAG.matches(it) &&
                    it.substringBefore('-').lowercase(java.util.Locale.ROOT) in BASE_LOCALES
            },
        ) {
            "Message domain '$name' has an invalid regional locale"
        }
    }

    private companion object {
        val BASE_LOCALES = setOf("en", "ru")
        val LOCALE_TAG = Regex("[a-zA-Z]{2,3}(?:-[a-zA-Z0-9]{2,8})*")
    }
}

fun interface MessageLocaleProvider {
    fun serverLocale(): java.util.Locale
}

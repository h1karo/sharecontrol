// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.messages

import java.nio.file.Path
import java.util.Collections
import java.util.Locale

class MessageCatalogSnapshot internal constructor(
    reference: Map<String, ReferenceTemplate>,
    installed: Map<String, Map<String, String>>,
    settings: LocaleSettings,
    configPath: Path,
    issues: List<CatalogDiagnostic>,
) {
    private val reference = reference.toMap()
    private val installed = installed.mapValues { (_, entries) -> entries.toMap() }
    private val mode = settings.mode
    private val console = findLocale(settings.console, this.installed.keys)
    private val default = findLocale(settings.default, this.installed.keys)
    val diagnostics: List<CatalogDiagnostic> =
        Collections.unmodifiableList(
            buildList {
                addAll(issues)
                if (console == null) {
                    add(missingConfiguredLocale(settings.console, configPath, "locale.console"))
                }

                if (default == null) {
                    add(missingConfiguredLocale(settings.default, configPath, "locale.default"))
                }
            },
        )

    internal fun template(
        message: Message,
        recipientLocale: Locale?,
    ): String {
        val locale =
            when {
                recipientLocale == null -> console
                mode == LocaleSettings.Mode.FORCE -> default
                else -> findLocale(recipientLocale, installed.keys) ?: default
            }
        val fullKey = "${message.domain}.${message.key}"
        return installed[locale]?.get(fullKey)
            ?: reference[fullKey]?.text
            ?: error("Unknown message key '$fullKey'")
    }
}

private fun findLocale(
    locale: Locale,
    installed: Set<String>,
): String? {
    if (locale.language.isEmpty()) {
        return null
    }

    val exact = locale.toLocaleKey()
    val base = Locale.of(locale.language).toLocaleKey()
    return when {
        exact in installed -> exact
        base in installed -> base
        else -> null
    }
}

private fun missingConfiguredLocale(
    locale: Locale,
    path: Path,
    key: String,
): CatalogDiagnostic = CatalogDiagnostic(locale.toLanguageTag(), path, key, "No match. Using packaged English.")

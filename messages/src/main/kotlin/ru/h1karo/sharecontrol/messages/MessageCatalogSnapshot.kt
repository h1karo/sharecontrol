// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.messages

import java.nio.file.Path
import java.util.Collections
import java.util.Locale

data class LocaleSettings(
    val console: Locale = Locale.ENGLISH,
    val default: Locale = Locale.ENGLISH,
    val mode: LocaleMode = LocaleMode.AUTO,
)

enum class LocaleMode {
    AUTO,
    FORCE,
}

fun interface MessageSnapshotProvider {
    fun snapshot(): MessageCatalogSnapshot
}

data class CatalogDiagnostic(
    val locale: String,
    val path: Path,
    val key: String?,
    val reason: String,
) {
    override fun toString(): String {
        val entry = key?.let { " key '$it'" }.orEmpty()
        return "Locale '$locale' at '$path'$entry: $reason"
    }
}

class MessageCatalogSnapshot internal constructor(
    private val reference: Map<String, ReferenceTemplate>,
    private val installed: Map<String, Map<String, String>>,
    settings: LocaleSettings,
    configPath: Path,
    issues: List<CatalogDiagnostic>,
) {
    private val mode = settings.mode
    private val console = findLocale(settings.console, installed.keys)
    private val default = findLocale(settings.default, installed.keys)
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
                mode == LocaleMode.FORCE -> default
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

data class ReferenceTemplate(
    val text: String,
    val parameters: Set<String>,
) {
    fun problem(value: String): String? {
        if (!hasTemplateContent(value)) {
            return "has no content"
        }

        val actual = argumentNames(value)
        return if (actual == parameters) {
            null
        } else {
            "has mismatched arguments (expected=${parameters.sorted()}, actual=${actual.sorted()}, " +
                "missing=${(parameters - actual).sorted()}, extra=${(actual - parameters).sorted()})"
        }
    }
}

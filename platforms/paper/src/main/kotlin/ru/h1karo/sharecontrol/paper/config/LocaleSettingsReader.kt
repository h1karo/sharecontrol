// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.config

import org.yaml.snakeyaml.nodes.NodeId
import org.yaml.snakeyaml.nodes.Tag
import org.yaml.snakeyaml.resolver.Resolver
import ru.h1karo.sharecontrol.messages.LocaleSettings
import ru.h1karo.sharecontrol.messages.parseLocaleTag
import java.util.Locale

internal object LocaleSettingsReader {
    private val LOCALE_KEYS = setOf("console", "default", "mode")

    fun read(
        root: Map<String, *>,
        yaml: String,
    ): LocaleSettings {
        val defaults = LocaleSettings()
        if ("locale" !in root) {
            return defaults
        }

        val locales = section(root["locale"], "locale")
        rejectUnknownKeys(locales, LOCALE_KEYS, "locale")
        val mode =
            if ("mode" in locales) {
                when (locales["mode"]) {
                    "auto" -> LocaleSettings.Mode.AUTO
                    "force" -> LocaleSettings.Mode.FORCE
                    else -> invalid("locale.mode", "expected auto or force")
                }
            } else {
                defaults.mode
            }

        // YAML 1.1 folds bare no into false. Re-read only locale tags with that spelling resolved as text.
        val languageTags =
            if (locales["console"] == false || locales["default"] == false) {
                section(parseRoot(yaml, LocaleResolver)["locale"], "locale")
            } else {
                locales
            }

        return LocaleSettings(
            console = readLocale(languageTags, "console", defaults.console),
            default = readLocale(languageTags, "default", defaults.default),
            mode = mode,
        )
    }

    private fun readLocale(
        section: Map<String, *>,
        field: String,
        fallback: Locale,
    ): Locale {
        if (field !in section) {
            return fallback
        }

        val path = "locale.$field"
        val tag = section[field] as? String ?: invalid(path, "expected a language tag")
        return parseLocaleTag(tag) ?: invalid(path, "invalid language tag")
    }

    private object LocaleResolver : Resolver() {
        override fun resolve(
            kind: NodeId,
            value: String?,
            implicit: Boolean,
        ): Tag =
            if (kind == NodeId.scalar && implicit && value.equals("no", ignoreCase = true)) {
                Tag.STR
            } else {
                super.resolve(kind, value, implicit)
            }
    }
}

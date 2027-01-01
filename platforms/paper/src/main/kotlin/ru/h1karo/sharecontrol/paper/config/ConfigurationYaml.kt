// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.config

import org.yaml.snakeyaml.DumperOptions
import org.yaml.snakeyaml.LoaderOptions
import org.yaml.snakeyaml.Yaml
import org.yaml.snakeyaml.constructor.SafeConstructor
import org.yaml.snakeyaml.representer.Representer
import org.yaml.snakeyaml.resolver.Resolver

@Suppress("TooGenericExceptionCaught")
internal fun parseRoot(
    yaml: String,
    resolver: Resolver = Resolver(),
): Map<String, *> {
    // SnakeYAML can throw NumberFormatException for malformed explicitly tagged scalars.
    val parsed =
        try {
            yamlParser(resolver).load<Any?>(yaml)
        } catch (failure: RuntimeException) {
            throw PluginConfigurationException("$", "invalid YAML: ${failure.message}", failure)
        }

    return section(parsed, "$")
}

private fun yamlParser(resolver: Resolver): Yaml {
    val options = LoaderOptions()
    options.setAllowDuplicateKeys(false)
    val dumper = DumperOptions()
    return Yaml(SafeConstructor(options), Representer(dumper), dumper, options, resolver)
}

internal fun section(
    value: Any?,
    path: String,
): Map<String, *> {
    val section = value as? Map<*, *> ?: invalid(path, "expected a mapping")
    if (section.keys.any { it !is String }) {
        invalid(path, "mapping keys must be strings")
    }

    @Suppress("UNCHECKED_CAST")
    return section as Map<String, *>
}

internal fun rejectUnknownKeys(
    section: Map<String, *>,
    allowedKeys: Set<String>,
    path: String,
) {
    val unknownKey = section.keys.firstOrNull { it !in allowedKeys } ?: return
    invalid(pathKey(path, unknownKey), "unknown configuration key")
}

internal fun invalid(
    path: String,
    detail: String,
): Nothing = throw PluginConfigurationException(path, detail)

internal fun pathKey(
    parentPath: String,
    key: String,
): String =
    if (key.matches(Regex("[A-Za-z0-9_-]+"))) {
        "$parentPath.$key"
    } else {
        """$parentPath["${key.replace("\\", "\\\\").replace("\"", "\\\"")}"]"""
    }

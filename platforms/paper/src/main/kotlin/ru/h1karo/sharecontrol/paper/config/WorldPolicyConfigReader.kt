// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.config

import org.yaml.snakeyaml.DumperOptions
import org.yaml.snakeyaml.LoaderOptions
import org.yaml.snakeyaml.Yaml
import org.yaml.snakeyaml.constructor.SafeConstructor
import org.yaml.snakeyaml.nodes.NodeId
import org.yaml.snakeyaml.nodes.Tag
import org.yaml.snakeyaml.representer.Representer
import org.yaml.snakeyaml.resolver.Resolver
import ru.h1karo.sharecontrol.core.blocks.BlockRules
import ru.h1karo.sharecontrol.core.blocks.CreativeBlockMaterial
import ru.h1karo.sharecontrol.core.blocks.MarkedBlockBreakPolicy
import java.util.Collections
import java.util.IllformedLocaleException
import java.util.Locale

/** Immutable configuration for defaults and world-name overrides. */
class WorldPolicySnapshot private constructor(
    val defaults: BlockRules,
    worldOverrides: Map<String, BlockRules>,
    val creativeAdmissionEnabled: Boolean,
    val serverLocale: Locale,
    private val creativeByDefault: Boolean,
    creativeOverrides: Map<String, Boolean>,
) {
    private val normalizedWorldOverrides =
        Collections.unmodifiableMap(
            worldOverrides.mapKeys { (worldName, _) -> normalizeWorldName(worldName) },
        )

    val worldOverrides: Map<String, BlockRules> =
        Collections.unmodifiableMap(worldOverrides.toMap())

    private val normalizedCreativeOverrides =
        creativeOverrides.mapKeys { (worldName, _) -> normalizeWorldName(worldName) }

    /** Resolve by the configured world name, including worlds loaded after plugin startup. */
    fun resolve(worldName: String): BlockRules = normalizedWorldOverrides[normalizeWorldName(worldName)] ?: defaults

    fun admitsCreative(worldName: String): Boolean =
        creativeAdmissionEnabled && (normalizedCreativeOverrides[normalizeWorldName(worldName)] ?: creativeByDefault)

    companion object {
        private val defaultMaterials =
            setOf(
                CreativeBlockMaterial.STONE,
                CreativeBlockMaterial.COBBLESTONE,
                CreativeBlockMaterial.OAK_PLANKS,
                CreativeBlockMaterial.BRICKS,
                CreativeBlockMaterial.GLASS,
                CreativeBlockMaterial.SMOOTH_STONE,
            )

        fun recovery(): WorldPolicySnapshot =
            WorldPolicySnapshot(
                defaults = BlockRules.protected(),
                worldOverrides = emptyMap(),
                creativeAdmissionEnabled = false,
                serverLocale = Locale.ENGLISH,
                creativeByDefault = false,
                creativeOverrides = emptyMap(),
            )

        internal fun validated(
            defaults: BlockRules,
            worldOverrides: Map<String, BlockRules>,
            serverLocale: Locale,
            creativeByDefault: Boolean,
            creativeOverrides: Map<String, Boolean>,
        ): WorldPolicySnapshot =
            WorldPolicySnapshot(
                defaults = defaults,
                worldOverrides = worldOverrides.toMap(),
                creativeAdmissionEnabled = true,
                serverLocale = serverLocale,
                creativeByDefault = creativeByDefault,
                creativeOverrides = creativeOverrides,
            )

        internal fun initialMaterials(): Set<CreativeBlockMaterial> = defaultMaterials
    }
}

/** A configuration failure with the YAML path that needs correction. */
class WorldPolicyConfigException(
    val path: String,
    detail: String,
    cause: Throwable? = null,
) : IllegalArgumentException("$path: $detail", cause)

/** Strictly parses the versioned world-policy YAML without depending on Bukkit runtime state. */
class WorldPolicyConfigReader {
    @Suppress("TooGenericExceptionCaught")
    fun read(yaml: String): WorldPolicySnapshot {
        // SnakeYAML can throw NumberFormatException for malformed explicitly tagged scalars.
        val parsed =
            try {
                yamlParser().load<Any?>(yaml)
            } catch (failure: RuntimeException) {
                throw WorldPolicyConfigException("$", "invalid YAML: ${failure.message}", failure)
            }
        val root = section(parsed, "$")

        rejectUnknownKeys(root, ROOT_KEYS, "$")

        val version =
            root["config-version"] as? Int
                ?: invalid("config-version", "expected an integer")
        if (version != CONFIG_VERSION) {
            invalid("config-version", "unsupported version $version, expected $CONFIG_VERSION")
        }

        val defaultsSection = section(root["defaults"], "defaults")
        rejectUnknownKeys(defaultsSection, POLICY_KEYS, "defaults")
        val creativeByDefault = readCreativeAdmission(defaultsSection, "defaults", true)
        val defaults =
            readPolicy(
                defaultsSection,
                "defaults",
                MarkedBlockBreakPolicy.PROTECT,
                WorldPolicySnapshot.initialMaterials(),
            )

        val overridesSection = section(root["worlds"], "worlds")
        val overrides = linkedMapOf<String, BlockRules>()
        val creativeOverrides = linkedMapOf<String, Boolean>()
        val normalizedWorldNames = mutableSetOf<String>()
        for ((key, value) in overridesSection) {
            val worldName = key as? String ?: invalid("worlds", "world names must be strings")
            val worldPath = pathKey("worlds", worldName)
            if (worldName.isBlank()) {
                invalid(worldPath, "world name cannot be blank")
            }

            if (!normalizedWorldNames.add(normalizeWorldName(worldName))) {
                invalid(worldPath, "ambiguous world override; world names must be unique ignoring case")
            }

            val worldSection = section(value, worldPath)
            rejectUnknownKeys(worldSection, POLICY_KEYS, worldPath)
            overrides[worldName] =
                readPolicy(worldSection, worldPath, defaults.markedBlockBreak, defaults.creativeMaterials)
            creativeOverrides[worldName] = readCreativeAdmission(worldSection, worldPath, creativeByDefault)
        }

        return WorldPolicySnapshot.validated(
            defaults,
            overrides,
            readServerLocale(root, yaml),
            creativeByDefault,
            creativeOverrides,
        )
    }

    private fun readCreativeAdmission(
        section: Map<*, *>,
        path: String,
        inherited: Boolean,
    ): Boolean =
        if ("creative-admission" in section) {
            section["creative-admission"] as? Boolean
                ?: invalid("$path.creative-admission", "expected a boolean")
        } else {
            inherited
        }

    private fun readServerLocale(
        root: Map<*, *>,
        yaml: String,
    ): Locale {
        val path = "server-locale"
        if (path !in root) {
            return Locale.ENGLISH
        }

        val configuredValue = root[path]
        // YAML 1.1 folds bare no into false. Resolve this field as text while preserving explicit YAML tags.
        val value =
            if (configuredValue == false) {
                yamlParser(LocaleResolver).load<Map<*, *>>(yaml)[path]
            } else {
                configuredValue
            }
        val tag = value as? String ?: invalid(path, "expected a language tag")
        val locale =
            try {
                Locale.Builder().setLanguageTag(tag.replace('_', '-')).build()
            } catch (failure: IllformedLocaleException) {
                throw WorldPolicyConfigException(path, "invalid language tag", failure)
            }
        if (locale.language.isEmpty()) {
            invalid(path, "expected a language tag with a language")
        }

        return locale
    }

    private fun readPolicy(
        section: Map<*, *>,
        path: String,
        inheritedBreakPolicy: MarkedBlockBreakPolicy,
        inheritedMaterials: Set<CreativeBlockMaterial>,
    ): BlockRules {
        val breakPolicy = readBreakPolicy(section, path, inheritedBreakPolicy)
        val materials =
            if ("creative-materials" !in section) {
                inheritedMaterials
            } else {
                readMaterials(section["creative-materials"], "$path.creative-materials")
            }

        val expandsDefaultMaterials = path != "defaults" && !inheritedMaterials.containsAll(materials)
        if (expandsDefaultMaterials) {
            invalid("$path.creative-materials", "world overrides may only narrow the default material set")
        }

        return BlockRules.of(breakPolicy, materials)
    }

    private fun readBreakPolicy(
        section: Map<*, *>,
        path: String,
        inherited: MarkedBlockBreakPolicy,
    ): MarkedBlockBreakPolicy {
        if ("marked-block-break" !in section) {
            return inherited
        }

        val policyPath = "$path.marked-block-break"
        val value = section["marked-block-break"] ?: invalid(policyPath, "cannot be null")
        val policyName = value as? String ?: invalid(policyPath, "expected a string")
        return when (policyName) {
            "protect" -> MarkedBlockBreakPolicy.PROTECT
            "dismantle-without-rewards" -> MarkedBlockBreakPolicy.DISMANTLE_WITHOUT_REWARDS
            else -> invalid(policyPath, "unsupported value '$policyName'")
        }
    }

    private fun readMaterials(
        value: Any?,
        path: String,
    ): Set<CreativeBlockMaterial> {
        val values = value as? List<*> ?: invalid(path, "expected a list of material keys")
        val materials = linkedSetOf<CreativeBlockMaterial>()
        for ((index, entry) in values.withIndex()) {
            val key = entry as? String ?: invalid("$path[$index]", "expected a material key")
            val material =
                CreativeBlockMaterial.fromKey(key)
                    ?: invalid("$path[$index]", "material '$key' is not on the verified building-material allowlist")
            if (!materials.add(material)) {
                invalid("$path[$index]", "duplicate material '$key'")
            }
        }

        return Collections.unmodifiableSet(materials)
    }

    private fun section(
        value: Any?,
        path: String,
    ): Map<*, *> {
        val section = value as? Map<*, *> ?: invalid(path, "expected a mapping")
        if (section.keys.any { it !is String }) {
            invalid(path, "mapping keys must be strings")
        }

        return section
    }

    private fun rejectUnknownKeys(
        section: Map<*, *>,
        allowedKeys: Set<String>,
        path: String,
    ) {
        val unknownKey = section.keys.firstOrNull { it !in allowedKeys } ?: return
        invalid(pathKey(path, unknownKey.toString()), "unknown configuration key")
    }

    private fun invalid(
        path: String,
        detail: String,
    ): Nothing = throw WorldPolicyConfigException(path, detail)

    private companion object {
        const val CONFIG_VERSION = 1
        val ROOT_KEYS = setOf("config-version", "server-locale", "defaults", "worlds")
        val POLICY_KEYS = setOf("marked-block-break", "creative-materials", "creative-admission")

        fun yamlParser(resolver: Resolver = Resolver()): Yaml {
            val options = LoaderOptions()
            options.setAllowDuplicateKeys(false)
            val dumper = DumperOptions()
            return Yaml(SafeConstructor(options), Representer(dumper), dumper, options, resolver)
        }
    }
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

private fun normalizeWorldName(worldName: String): String = worldName.lowercase(Locale.ROOT)

private fun pathKey(
    parentPath: String,
    key: String,
): String =
    if (key.matches(Regex("[A-Za-z0-9_-]+"))) {
        "$parentPath.$key"
    } else {
        """$parentPath["${key.replace("\\", "\\\\").replace("\"", "\\\"")}"]"""
    }

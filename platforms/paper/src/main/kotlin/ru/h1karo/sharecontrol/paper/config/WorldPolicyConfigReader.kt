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
import ru.h1karo.sharecontrol.messages.LocaleSettings
import ru.h1karo.sharecontrol.messages.parseLocaleTag
import ru.h1karo.sharecontrol.updates.UpdateSettings
import java.util.Collections
import java.util.Locale

/** Immutable configuration for defaults and world-name overrides. */
@Suppress("LongParameterList")
class WorldPolicySnapshot private constructor(
    val defaults: BlockRules,
    worldOverrides: Map<String, BlockRules>,
    val creativeAdmissionEnabled: Boolean,
    val locales: LocaleSettings,
    private val creativeByDefault: Boolean,
    creativeOverrides: Map<String, Boolean>,
    val updates: UpdateSettings,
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
                locales = DEFAULT_LOCALES,
                creativeByDefault = false,
                creativeOverrides = emptyMap(),
                updates = UpdateSettings(backgroundChecks = false, notifyOnJoin = false),
            )

        internal fun validated(
            defaults: BlockRules,
            worldOverrides: Map<String, BlockRules>,
            locales: LocaleSettings,
            creativeByDefault: Boolean,
            creativeOverrides: Map<String, Boolean>,
            updates: UpdateSettings,
        ): WorldPolicySnapshot =
            WorldPolicySnapshot(
                defaults = defaults,
                worldOverrides = worldOverrides.toMap(),
                creativeAdmissionEnabled = true,
                locales = locales,
                creativeByDefault = creativeByDefault,
                creativeOverrides = creativeOverrides,
                updates = updates,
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
    fun read(yaml: String): WorldPolicySnapshot {
        val root = parseRoot(yaml)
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
            defaults = defaults,
            worldOverrides = overrides,
            locales = readLocaleSettings(root, yaml),
            creativeByDefault = creativeByDefault,
            creativeOverrides = creativeOverrides,
            updates = readUpdates(root),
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

    @Suppress("TooGenericExceptionCaught")
    private fun parseRoot(
        yaml: String,
        resolver: Resolver = Resolver(),
    ): Map<*, *> {
        // SnakeYAML can throw NumberFormatException for malformed explicitly tagged scalars.
        val parsed =
            try {
                yamlParser(resolver).load<Any?>(yaml)
            } catch (failure: RuntimeException) {
                throw WorldPolicyConfigException("$", "invalid YAML: ${failure.message}", failure)
            }
        return section(parsed, "$")
    }

    private fun readUpdates(root: Map<*, *>): UpdateSettings {
        val defaults = UpdateSettings()
        if ("updates" !in root) {
            return defaults
        }

        val updates = section(root["updates"], "updates")
        rejectUnknownKeys(updates, UPDATE_KEYS, "updates")

        fun flag(
            key: String,
            default: Boolean,
        ): Boolean {
            if (key !in updates) {
                return default
            }

            return updates[key] as? Boolean ?: invalid("updates.$key", "expected a boolean")
        }

        val minutes =
            if ("interval-minutes" in updates) {
                (updates["interval-minutes"] as? Int)?.takeIf { it > 0 }
                    ?: invalid("updates.interval-minutes", "expected a positive integer")
            } else {
                defaults.intervalMinutes
            }

        return UpdateSettings(
            backgroundChecks = flag("background-checks", defaults.backgroundChecks),
            intervalMinutes = minutes,
            notifyOnJoin = flag("notify-on-join", defaults.notifyOnJoin),
        )
    }

    private fun readLocaleSettings(
        root: Map<*, *>,
        yaml: String,
    ): LocaleSettings {
        if ("locale" !in root) {
            return DEFAULT_LOCALES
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
                LocaleSettings.Mode.AUTO
            }

        // YAML 1.1 folds bare no into false. Re-read only locale tags with that spelling resolved as text.
        val languageTags =
            if (locales["console"] == false || locales["default"] == false) {
                section(parseRoot(yaml, LocaleResolver)["locale"], "locale")
            } else {
                locales
            }

        return LocaleSettings(
            console = readLocale(languageTags, "console"),
            default = readLocale(languageTags, "default"),
            mode = mode,
        )
    }

    private fun readLocale(
        section: Map<*, *>,
        field: String,
    ): Locale {
        if (field !in section) {
            return Locale.ENGLISH
        }

        val path = "locale.$field"
        val tag = section[field] as? String ?: invalid(path, "expected a language tag")
        return parseLocaleTag(tag) ?: invalid(path, "invalid language tag")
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

    private companion object {
        const val CONFIG_VERSION = 1
        val ROOT_KEYS = setOf("config-version", "locale", "defaults", "worlds", "updates")
        val UPDATE_KEYS = setOf("background-checks", "interval-minutes", "notify-on-join")
        val LOCALE_KEYS = setOf("console", "default", "mode")
        val POLICY_KEYS = setOf("marked-block-break", "creative-materials", "creative-admission")

        fun yamlParser(resolver: Resolver): Yaml {
            val options = LoaderOptions()
            options.setAllowDuplicateKeys(false)
            val dumper = DumperOptions()
            return Yaml(SafeConstructor(options), Representer(dumper), dumper, options, resolver)
        }
    }
}

private val DEFAULT_LOCALES =
    LocaleSettings(
        console = Locale.ENGLISH,
        default = Locale.ENGLISH,
        mode = LocaleSettings.Mode.AUTO,
    )

private fun invalid(
    path: String,
    detail: String,
): Nothing = throw WorldPolicyConfigException(path, detail)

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

// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.config

import ru.h1karo.sharecontrol.core.blocks.policy.BlockRules
import ru.h1karo.sharecontrol.core.blocks.policy.BlockRules.MarkedBlockBreakPolicy
import ru.h1karo.sharecontrol.core.blocks.policy.CreativeBlockMaterial
import java.util.Collections

internal object WorldPoliciesReader {
    private val POLICY_KEYS = setOf("marked-block-break", "creative-materials", "creative-admission")

    fun read(root: Map<*, *>): WorldPolicies {
        val defaultsSection = section(root["defaults"], "defaults")
        rejectUnknownKeys(defaultsSection, POLICY_KEYS, "defaults")
        val creativeByDefault = readCreativeAdmission(defaultsSection, "defaults", inherited = true)
        val defaults =
            readPolicy(
                defaultsSection,
                "defaults",
                MarkedBlockBreakPolicy.PROTECT,
                WorldPolicies.initialMaterials(),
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

            if (!normalizedWorldNames.add(WorldPolicies.normalizeWorldName(worldName))) {
                invalid(worldPath, "ambiguous world override; world names must be unique ignoring case")
            }

            val worldSection = section(value, worldPath)
            rejectUnknownKeys(worldSection, POLICY_KEYS, worldPath)
            overrides[worldName] =
                readPolicy(worldSection, worldPath, defaults.markedBlockBreak, defaults.creativeMaterials)
            creativeOverrides[worldName] = readCreativeAdmission(worldSection, worldPath, creativeByDefault)
        }

        return WorldPolicies.validated(
            defaults = defaults,
            worldOverrides = overrides,
            creativeByDefault = creativeByDefault,
            creativeOverrides = creativeOverrides,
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
                CreativeBlockMaterial.findByKey(key)
                    ?: invalid("$path[$index]", "material '$key' is not on the verified building-material allowlist")
            if (!materials.add(material)) {
                invalid("$path[$index]", "duplicate material '$key'")
            }
        }

        return Collections.unmodifiableSet(materials)
    }
}

// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.config

import ru.h1karo.sharecontrol.core.blocks.policy.BlockRules
import ru.h1karo.sharecontrol.core.blocks.policy.BlockRules.MarkedBlockBreakPolicy
import ru.h1karo.sharecontrol.core.blocks.policy.CreativeBlockMaterial
import ru.h1karo.sharecontrol.paper.config.WorldPolicies.Name
import ru.h1karo.sharecontrol.paper.config.WorldPolicies.Policy
import java.util.Collections

internal object WorldPoliciesReader {
    private val POLICY_KEYS = setOf("marked-block-break", "creative-materials", "creative-admission")

    private val defaultMaterials =
        setOf(
            CreativeBlockMaterial.STONE,
            CreativeBlockMaterial.COBBLESTONE,
            CreativeBlockMaterial.OAK_PLANKS,
            CreativeBlockMaterial.BRICKS,
            CreativeBlockMaterial.GLASS,
            CreativeBlockMaterial.SMOOTH_STONE,
        )

    fun read(root: Map<String, *>): WorldPolicies {
        val defaultsSection = section(root["defaults"], "defaults")
        rejectUnknownKeys(defaultsSection, POLICY_KEYS, "defaults")
        val creativeByDefault = readCreativeAdmission(defaultsSection, "defaults", inherited = true)
        val rules = readPolicy(defaultsSection, "defaults", MarkedBlockBreakPolicy.PROTECT, defaultMaterials)
        val defaults = Policy(rules, creativeByDefault)
        val worlds = section(root["worlds"], "worlds")
        return WorldPolicies.validated(defaults, readOverrides(worlds, defaults))
    }

    private fun readOverrides(
        worlds: Map<String, *>,
        defaults: Policy,
    ): Map<Name, Policy> {
        val overrides = linkedMapOf<Name, Policy>()
        for ((worldName, value) in worlds) {
            val path = pathKey("worlds", worldName)
            if (worldName.isBlank()) {
                invalid(path, "world name cannot be blank")
            }

            val name = Name(worldName)
            if (name in overrides) {
                invalid(path, "ambiguous world override; world names must be unique ignoring case")
            }

            val world = section(value, path)
            rejectUnknownKeys(world, POLICY_KEYS, path)
            val rules = readPolicy(world, path, defaults.rules.markedBlockBreak, defaults.rules.creativeMaterials)
            overrides[name] = Policy(rules, readCreativeAdmission(world, path, defaults.admitsCreative))
        }

        return overrides
    }

    private fun readCreativeAdmission(
        section: Map<String, *>,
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
        section: Map<String, *>,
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
        section: Map<String, *>,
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

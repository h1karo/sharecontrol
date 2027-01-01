// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.config

import ru.h1karo.sharecontrol.core.blocks.policy.BlockRules
import java.util.Collections
import java.util.Locale

/** Immutable configuration for defaults and world-name overrides. */
class WorldPolicies private constructor(
    private val defaultPolicy: Policy,
    overrides: Map<Name, Policy>,
    val creativeAdmissionEnabled: Boolean,
) {
    internal class Policy(
        val rules: BlockRules,
        val admitsCreative: Boolean,
    )

    /** Preserve display spelling while using the same identity for validation and lookup. */
    internal class Name(
        val spelling: String,
    ) {
        private val normalized = spelling.lowercase(Locale.ROOT)

        override fun equals(other: Any?): Boolean = other is Name && normalized == other.normalized

        override fun hashCode(): Int = normalized.hashCode()
    }

    private val policies = overrides.toMap()
    val defaults: BlockRules = defaultPolicy.rules
    val worldOverrides: Map<String, BlockRules> =
        Collections.unmodifiableMap(policies.entries.associate { (name, policy) -> name.spelling to policy.rules })

    private fun policy(worldName: String): Policy = policies[Name(worldName)] ?: defaultPolicy

    fun resolve(worldName: String): BlockRules = policy(worldName).rules

    fun admitsCreative(worldName: String): Boolean = creativeAdmissionEnabled && policy(worldName).admitsCreative

    companion object {
        fun recovery(): WorldPolicies =
            WorldPolicies(
                Policy(BlockRules.protected(), admitsCreative = false),
                emptyMap(),
                creativeAdmissionEnabled = false,
            )

        internal fun validated(
            defaults: Policy,
            overrides: Map<Name, Policy>,
        ): WorldPolicies = WorldPolicies(defaults, overrides, creativeAdmissionEnabled = true)
    }
}

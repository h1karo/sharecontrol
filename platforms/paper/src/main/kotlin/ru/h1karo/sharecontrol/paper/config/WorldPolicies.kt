// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.config

import ru.h1karo.sharecontrol.core.blocks.policy.BlockRules
import ru.h1karo.sharecontrol.core.blocks.policy.CreativeBlockMaterial
import java.util.Collections
import java.util.Locale

/** Immutable configuration for defaults and world-name overrides. */
class WorldPolicies private constructor(
    val defaults: BlockRules,
    worldOverrides: Map<String, BlockRules>,
    val creativeAdmissionEnabled: Boolean,
    private val creativeByDefault: Boolean,
    creativeOverrides: Map<String, Boolean>,
) {
    val worldOverrides: Map<String, BlockRules> = Collections.unmodifiableMap(worldOverrides.toMap())

    private val normalizedWorldOverrides = this.worldOverrides.mapKeys { (name, _) -> normalizeWorldName(name) }
    private val normalizedCreativeOverrides =
        creativeOverrides.toMap().mapKeys { (worldName, _) -> normalizeWorldName(worldName) }

    /** Resolve by the configured world name, including worlds loaded after plugin startup. */
    fun resolve(worldName: String): BlockRules = normalizedWorldOverrides[normalizeWorldName(worldName)] ?: defaults

    fun admitsCreative(worldName: String): Boolean =
        creativeAdmissionEnabled && (normalizedCreativeOverrides[normalizeWorldName(worldName)] ?: creativeByDefault)

    companion object {
        internal fun normalizeWorldName(worldName: String): String = worldName.lowercase(Locale.ROOT)

        private val defaultMaterials =
            setOf(
                CreativeBlockMaterial.STONE,
                CreativeBlockMaterial.COBBLESTONE,
                CreativeBlockMaterial.OAK_PLANKS,
                CreativeBlockMaterial.BRICKS,
                CreativeBlockMaterial.GLASS,
                CreativeBlockMaterial.SMOOTH_STONE,
            )

        fun recovery(): WorldPolicies =
            WorldPolicies(
                defaults = BlockRules.protected(),
                worldOverrides = emptyMap(),
                creativeAdmissionEnabled = false,
                creativeByDefault = false,
                creativeOverrides = emptyMap(),
            )

        internal fun validated(
            defaults: BlockRules,
            worldOverrides: Map<String, BlockRules>,
            creativeByDefault: Boolean,
            creativeOverrides: Map<String, Boolean>,
        ): WorldPolicies =
            WorldPolicies(
                defaults = defaults,
                worldOverrides = worldOverrides,
                creativeAdmissionEnabled = true,
                creativeByDefault = creativeByDefault,
                creativeOverrides = creativeOverrides,
            )

        internal fun initialMaterials(): Set<CreativeBlockMaterial> = defaultMaterials
    }
}

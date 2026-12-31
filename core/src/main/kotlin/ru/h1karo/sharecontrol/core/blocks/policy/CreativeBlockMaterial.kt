// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.core.blocks.policy

/** Materials whose ordinary building-block behavior has been reviewed for Creative admission. */
enum class CreativeBlockMaterial(
    val key: String,
    val multipart: Boolean = false,
) {
    STONE("stone"),
    COBBLESTONE("cobblestone"),
    OAK_PLANKS("oak_planks"),
    BRICKS("bricks"),
    GLASS("glass"),
    SMOOTH_STONE("smooth_stone"),
    DIAMOND_ORE("diamond_ore"),
    WHITE_BED("white_bed", multipart = true),
    ;

    companion object {
        private val byKey = entries.associateBy(CreativeBlockMaterial::key)

        fun findByKey(key: String): CreativeBlockMaterial? = byKey[key]

        fun isMultipart(key: String?): Boolean = key != null && findByKey(key)?.multipart == true
    }
}

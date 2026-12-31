// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks.marks

import org.bukkit.Material
import org.bukkit.block.data.Bisected
import org.bukkit.block.data.BlockData
import org.bukkit.block.data.type.Bed
import org.bukkit.block.data.type.Chest
import org.bukkit.block.data.type.Piston
import org.bukkit.block.data.type.Stairs
import org.bukkit.block.data.type.TechnicalPiston
import org.bukkit.block.data.type.TrapDoor
import ru.h1karo.sharecontrol.core.blocks.policy.CreativeBlockMaterial

internal fun storedMaterialMayHaveMultiplePositions(materialKey: String): Boolean {
    if (CreativeBlockMaterial.isMultipart(materialKey)) {
        return true
    }

    val material = Material.matchMaterial(materialKey)?.takeIf(Material::isBlock)
    val data = material?.createBlockData()
    // The record holds no chest pairing or piston extension information.
    return when (data) {
        is Chest, is Piston -> true
        else -> data?.hasMultiplePositions() == true
    }
}

internal fun BlockData.hasMultiplePositions(): Boolean =
    when (this) {
        is Stairs, is TrapDoor -> false
        is Chest -> type != Chest.Type.SINGLE
        is Piston -> isExtended
        is Bed, is Bisected, is TechnicalPiston -> true
        else -> false
    }

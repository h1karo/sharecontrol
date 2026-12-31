// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.command.blocks

import org.bukkit.Material

/** Recognizes vanilla ore blocks even when a data pack replaces the server ore tag. */
internal fun Material.isVanillaOre(): Boolean = this == Material.ANCIENT_DEBRIS || name.endsWith("_ORE")

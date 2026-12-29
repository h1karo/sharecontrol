// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.core.profiles

import ru.h1karo.sharecontrol.core.profiles.inventory.InventorySnapshot

data class ProfileTransition(
    val generation: Long,
    val source: ProfileMode,
    val target: ProfileMode,
    val phase: Phase,
    val sourceSnapshot: InventorySnapshot,
    val targetSnapshot: InventorySnapshot,
) {
    internal fun hasSize(size: Int): Boolean = sourceSnapshot.slots.size == size && targetSnapshot.slots.size == size

    enum class Phase {
        PREPARED,
        APPLIED,
    }
}

// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.core.profiles.inventory

import java.util.Collections
import java.util.Objects

/** Owns the slot order, including empty slots, independently of the caller's inventory. */
class InventorySnapshot private constructor(
    slots: List<ItemData?>,
    val selectedSlot: Int,
    val level: Int,
    val progress: Float,
    val totalExperience: Int,
    previous: InventorySnapshot?,
) {
    constructor(
        slots: List<ItemData?>,
        selectedSlot: Int,
        level: Int,
        progress: Float,
        totalExperience: Int,
    ) : this(slots, selectedSlot, level, progress, totalExperience, previous = null)

    val slots: List<ItemData?> =
        if (slots === previous?.slots) slots else Collections.unmodifiableList(ArrayList(slots))

    fun hasResources(): Boolean = slots.any { it != null } || hasExperience()

    private fun hasExperience(): Boolean = level != 0 || progress != 0f || totalExperience != 0

    fun copy(
        slots: List<ItemData?> = this.slots,
        selectedSlot: Int = this.selectedSlot,
        level: Int = this.level,
        progress: Float = this.progress,
        totalExperience: Int = this.totalExperience,
    ): InventorySnapshot =
        InventorySnapshot(
            slots,
            selectedSlot = selectedSlot,
            level = level,
            progress = progress,
            totalExperience = totalExperience,
            previous = this,
        )

    override fun equals(other: Any?): Boolean {
        if (other !is InventorySnapshot || slots != other.slots || selectedSlot != other.selectedSlot) {
            return false
        }

        val sameProgress = progress.toBits() == other.progress.toBits()
        return level == other.level && sameProgress && totalExperience == other.totalExperience
    }

    override fun hashCode(): Int = Objects.hash(slots, selectedSlot, level, progress, totalExperience)

    companion object {
        fun empty(size: Int): InventorySnapshot =
            InventorySnapshot(List(size) { null }, selectedSlot = 0, level = 0, progress = 0f, totalExperience = 0)
    }
}

// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.core.blocks.actions

import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarkReadResult
import ru.h1karo.sharecontrol.core.blocks.marks.BlockPosition
import java.util.Collections

class DestructionPlan(
    preserved: Set<BlockPosition>,
) {
    val preserved: Set<BlockPosition> = Collections.unmodifiableSet(preserved.toSet())

    fun copy(preserved: Set<BlockPosition> = this.preserved): DestructionPlan = DestructionPlan(preserved)

    override fun equals(other: Any?): Boolean = other is DestructionPlan && preserved == other.preserved

    override fun hashCode(): Int = preserved.hashCode()

    companion object {
        fun decide(candidates: Map<BlockPosition, BlockMarkReadResult>): DestructionPlan? {
            val preserved = mutableSetOf<BlockPosition>()
            for ((position, read) in candidates) {
                when (read) {
                    BlockMarkReadResult.Unmarked -> Unit
                    is BlockMarkReadResult.Marked -> preserved += position
                    is BlockMarkReadResult.MaterialMismatch, BlockMarkReadResult.Unavailable -> return null
                }
            }

            return DestructionPlan(preserved)
        }
    }
}

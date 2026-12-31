// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks.movement.journal

import ru.h1karo.sharecontrol.core.blocks.marks.BlockMark
import ru.h1karo.sharecontrol.core.blocks.marks.BlockPosition
import java.util.Collections
import java.util.Objects

internal class MovementIntent(
    before: Map<BlockPosition, State>,
    after: Map<BlockPosition, State>,
) {
    data class State(
        val data: String,
        val mark: BlockMark?,
    )

    val before: Map<BlockPosition, State> = Collections.unmodifiableMap(before.toMap())
    val after: Map<BlockPosition, State> = Collections.unmodifiableMap(after.toMap())

    // A one-tick pulse can retract the actuator before the pushed blocks finish animating.
    // The complete payload must still match exactly, including all overlapping positions.
    private val extendedHead =
        this.after.entries
            .singleOrNull { it.value.isHead() }
            ?.key
    private val extendedBase =
        this.after.entries
            .singleOrNull { it.value.isExtendedBase() }
            ?.key

    private fun State.isHead(): Boolean = data.startsWith("minecraft:piston_head[")

    private fun State.isExtendedBase(): Boolean {
        val type = data.substringBefore('[')
        val piston = type == "minecraft:piston" || type == "minecraft:sticky_piston"
        return piston && "extended=true" in data
    }

    fun extends(
        base: BlockPosition,
        head: BlockPosition,
    ): Boolean = base == extendedBase && head == extendedHead

    fun matchesResult(live: Map<BlockPosition, String>): Boolean {
        val expected = after.mapValues { it.value.data }
        if (live == expected) {
            return true
        }

        return if (extendedBase != null && extendedHead != null) {
            val retracted = before.getValue(extendedBase).data
            live == expected + (extendedBase to retracted) + (extendedHead to "minecraft:air")
        } else {
            false
        }
    }

    fun copy(
        before: Map<BlockPosition, State> = this.before,
        after: Map<BlockPosition, State> = this.after,
    ): MovementIntent = MovementIntent(before = before, after = after)

    override fun equals(other: Any?): Boolean {
        if (other !is MovementIntent) {
            return false
        }

        return before == other.before && after == other.after
    }

    override fun hashCode(): Int = Objects.hash(before, after)
}

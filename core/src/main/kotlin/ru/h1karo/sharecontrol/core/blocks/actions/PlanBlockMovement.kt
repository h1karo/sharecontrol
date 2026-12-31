// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.core.blocks.actions

import ru.h1karo.sharecontrol.core.blocks.marks.BlockMark
import ru.h1karo.sharecontrol.core.blocks.marks.BlockPosition
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatchSnapshot
import ru.h1karo.sharecontrol.core.blocks.policy.BlockRules
import java.util.Collections
import java.util.Objects

/** Only eligible, independent records can travel. No player or mining permission participates. */
object PlanBlockMovement {
    /** A null target means destruction at the source. Targets may themselves be sources. */
    data class BlockTransfer(
        val source: BlockPosition,
        val target: BlockPosition?,
        val supported: Boolean,
    )

    class BlockMovement(
        val snapshot: BlockMarkBatchSnapshot,
        result: Map<BlockPosition, BlockMark?>,
    ) {
        val result: Map<BlockPosition, BlockMark?> = Collections.unmodifiableMap(result.toMap())

        fun copy(
            snapshot: BlockMarkBatchSnapshot = this.snapshot,
            result: Map<BlockPosition, BlockMark?> = this.result,
        ): BlockMovement = BlockMovement(snapshot, result)

        override fun equals(other: Any?): Boolean {
            if (other !is BlockMovement) {
                return false
            }

            return snapshot == other.snapshot && result == other.result
        }

        override fun hashCode(): Int = Objects.hash(snapshot, result)
    }

    fun decide(
        snapshot: BlockMarkBatchSnapshot,
        materials: Map<BlockPosition, String>,
        transfers: List<BlockTransfer>,
        rules: BlockRules,
    ): BlockMovement? {
        val marks = snapshot.marks
        if (materials.keys != marks.keys || !snapshot.canWrite || !validMapping(marks.keys, transfers)) {
            return null
        }

        val invalidMark = hasIneligibleMark(marks, materials, transfers, rules)
        val result = marks.keys.associateWith<BlockPosition, BlockMark?> { null }.toMutableMap()
        for ((source, target) in transfers) {
            if (target != null) {
                result[target] = marks[source]
            }
        }

        return if (invalidMark) null else BlockMovement(snapshot, result)
    }

    private fun hasIneligibleMark(
        marks: Map<BlockPosition, BlockMark?>,
        materials: Map<BlockPosition, String>,
        transfers: List<BlockTransfer>,
        rules: BlockRules,
    ): Boolean {
        val moving = transfers.filter { it.target != null }.mapTo(mutableSetOf()) { it.source }
        return marks.any { (position, mark) ->
            mark ?: return@any false
            val stationaryOrStale = position !in moving || materials[position] != mark.materialKey
            stationaryOrStale || !rules.allowsSinglePositionMark(mark.materialKey)
        }
    }

    private fun validMapping(
        positions: Set<BlockPosition>,
        transfers: List<BlockTransfer>,
    ): Boolean {
        val sources = transfers.map { it.source }.toSet()
        val targets = transfers.mapNotNull { it.target }
        val invalidSources = transfers.size != sources.size || !positions.containsAll(sources)
        val invalidTargets = targets.distinct().size != targets.size || !positions.containsAll(targets)
        if (invalidSources || invalidTargets || transfers.any { !it.supported }) {
            return false
        }

        return translated(transfers)
    }

    private fun translated(transfers: List<BlockTransfer>): Boolean {
        val offsets =
            transfers.mapNotNull { (source, target) ->
                target ?: return@mapNotNull null
                if (source.world != target.world) {
                    return false
                }

                listOf(target.x - source.x, target.y - source.y, target.z - source.z)
            }
        val directions = offsets.distinct()
        return directions.isEmpty() || (directions.size == 1 && directions.single().sorted() in unitOffsets)
    }

    private val unitOffsets = setOf(listOf(-1, 0, 0), listOf(0, 0, 1))
}

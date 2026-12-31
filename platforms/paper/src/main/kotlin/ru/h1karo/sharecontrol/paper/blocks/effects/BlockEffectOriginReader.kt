// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks.effects

import org.bukkit.Material
import org.bukkit.block.Block
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarkReadResult
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarks
import ru.h1karo.sharecontrol.core.blocks.marks.edit.InspectBlockMark
import ru.h1karo.sharecontrol.paper.blocks.beds.BedOriginReader
import ru.h1karo.sharecontrol.paper.blocks.changes.reservations.PendingBlockLookup
import ru.h1karo.sharecontrol.paper.blocks.position.isBlockChunkLoaded
import ru.h1karo.sharecontrol.paper.blocks.position.position

internal class BlockEffectOriginReader(
    marks: BlockMarks,
    private val pending: PendingBlockLookup,
    private val beds: BedOriginReader,
) {
    private val inspectBlockMark = InspectBlockMark(marks)

    // Whole effects first discard out-of-world entries. Selective blasts must account for every entry.
    fun readWithinHeight(candidates: Iterable<Block>): List<BlockMarkReadResult> =
        candidates
            .filter { block -> block.y in block.world.minHeight until block.world.maxHeight }
            .map(::readCandidate)

    fun readCandidate(block: Block): BlockMarkReadResult {
        val outside = block.y !in block.world.minHeight until block.world.maxHeight
        if (outside || pending.contains(block.position()) || !block.isBlockChunkLoaded()) {
            return BlockMarkReadResult.Unavailable
        }

        // Destroying one unmarked half also destroys its counterpart outside the blast list.
        return if (block.type == Material.WHITE_BED) {
            when (val bed = beds.inspect(block)) {
                BedOriginReader.Result.Unavailable -> BlockMarkReadResult.Unavailable
                BedOriginReader.Result.Unmarked -> BlockMarkReadResult.Unmarked
                is BedOriginReader.Result.Marked -> BlockMarkReadResult.Marked(bed.mark)
            }
        } else {
            inspectBlockMark(block.position(), block.type.key.key)
        }
    }
}

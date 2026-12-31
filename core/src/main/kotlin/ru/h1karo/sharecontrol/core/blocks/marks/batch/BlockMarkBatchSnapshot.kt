// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.core.blocks.marks.batch

import ru.h1karo.sharecontrol.core.blocks.marks.BlockMark
import ru.h1karo.sharecontrol.core.blocks.marks.BlockPosition
import java.util.Collections

/** Every requested position has an entry. A null record represents a known empty mark. */
class BlockMarkBatchSnapshot(
    marks: Map<BlockPosition, BlockMark?>,
    /** Whether the snapshot's storage boundary supports a write covering all positions. */
    val canWrite: Boolean,
) {
    val marks: Map<BlockPosition, BlockMark?> = Collections.unmodifiableMap(marks.toMap())
}

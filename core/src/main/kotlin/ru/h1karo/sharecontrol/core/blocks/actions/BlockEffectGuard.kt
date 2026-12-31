// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.core.blocks.actions

import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarkReadResult

/** Stops a whole movement or explosion when any candidate origin cannot be established empty. */
object BlockEffectGuard {
    fun shouldCancel(candidateMarks: Iterable<BlockMarkReadResult>): Boolean =
        candidateMarks.any { mark -> mark != BlockMarkReadResult.Unmarked }
}

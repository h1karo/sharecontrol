// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks.beds.refunds.codec

import ru.h1karo.sharecontrol.core.context.PlayerMode

internal object BedRefundModeCodec {
    private const val MANUAL_MODE = 0
    private const val SURVIVAL_MODE = 1
    private const val CREATIVE_MODE = 2
    private const val ADVENTURE_MODE = 3

    fun encode(mode: PlayerMode?): Int =
        when (mode) {
            null -> MANUAL_MODE
            PlayerMode.SURVIVAL -> SURVIVAL_MODE
            PlayerMode.CREATIVE -> CREATIVE_MODE
            PlayerMode.ADVENTURE -> ADVENTURE_MODE
            PlayerMode.SPECTATOR -> error("Spectator cannot own a bed refund")
        }

    fun decode(code: Int): PlayerMode? =
        when (code) {
            MANUAL_MODE -> null
            SURVIVAL_MODE -> PlayerMode.SURVIVAL
            CREATIVE_MODE -> PlayerMode.CREATIVE
            ADVENTURE_MODE -> PlayerMode.ADVENTURE
            else -> throw IllegalArgumentException("Unknown bed refund mode $code")
        }
}

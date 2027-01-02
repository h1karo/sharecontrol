// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks.beds.refunds.processing

import org.bukkit.entity.Player
import ru.h1karo.sharecontrol.core.context.PlayerMode
import ru.h1karo.sharecontrol.core.profiles.ProfileAccess
import ru.h1karo.sharecontrol.paper.context.playerMode
import ru.h1karo.sharecontrol.paper.event.profiles.access.ProfileActionGuard
import java.util.UUID

internal class BedRefundRecipients(
    private val profiles: ProfileAccess,
    private val actions: ProfileActionGuard,
    private val findPlayer: (UUID) -> Player?,
) {
    fun find(id: UUID): Player? = findPlayer(id)

    fun findReady(
        id: UUID,
        requested: PlayerMode?,
    ): Player? {
        val mode = requested ?: return null
        val state = profiles.state(id)
        val ready = state.readyFor(mode)
        return find(id)?.takeIf { player ->
            val connectedProfile = player.isConnected && !player.isDead && player.gameMode.playerMode() == mode
            ready && connectedProfile && !actions.blocks(player)
        }
    }

    fun isStillReady(
        id: UUID,
        requested: PlayerMode?,
        expected: Player,
    ): Boolean = findReady(id, requested) === expected
}

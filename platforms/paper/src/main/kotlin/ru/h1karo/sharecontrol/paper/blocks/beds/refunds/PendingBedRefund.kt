// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks.beds.refunds

import ru.h1karo.sharecontrol.core.context.PlayerMode
import ru.h1karo.sharecontrol.core.profiles.inventory.ItemData
import java.util.UUID

internal data class PendingBedRefund(
    val id: UUID,
    val playerId: UUID,
    val mainHandSlot: Int?,
    val mode: PlayerMode?,
    val item: ItemData,
)

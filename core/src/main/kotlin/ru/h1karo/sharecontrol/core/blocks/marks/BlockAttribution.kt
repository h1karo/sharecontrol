// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.core.blocks.marks

import java.util.UUID

/** Attribution available when a player places a Creative-origin block. */
data class BlockAttribution(
    val playerId: UUID,
)

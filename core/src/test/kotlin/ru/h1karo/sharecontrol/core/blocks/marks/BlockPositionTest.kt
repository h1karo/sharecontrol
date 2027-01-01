// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.core.blocks.marks

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test
import ru.h1karo.sharecontrol.core.context.WorldId
import java.util.UUID

internal class BlockPositionTest {
    private val world = WorldId(UUID.fromString("a3bb189e-8bf9-3888-9912-ace4e6543002"))
    private val position = BlockPosition(world, -17, -64, 32)

    @Test
    fun worldAndSignedCoordinatesArePartOfPositionIdentity() {
        val otherWorld = WorldId(UUID.fromString("c9bb189e-8bf9-3888-9912-ace4e6543002"))

        assertEquals(BlockPosition(world, -17, -64, 32), position)
        assertFalse(position == BlockPosition(otherWorld, -17, -64, 32))
        assertFalse(position == BlockPosition(world, -17, -63, 32))
    }
}

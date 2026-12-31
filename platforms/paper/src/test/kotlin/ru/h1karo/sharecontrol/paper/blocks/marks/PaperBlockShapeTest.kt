// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks.marks

import org.bukkit.block.data.BlockData
import org.bukkit.block.data.type.Chest
import org.bukkit.block.data.type.Piston
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.lang.reflect.Proxy

internal class PaperBlockShapeTest {
    @Test
    fun readsChestPairingFromLiveBlockData() {
        assertFalse(blockData(Chest::class.java, "getType", Chest.Type.SINGLE).hasMultiplePositions())
        assertTrue(blockData(Chest::class.java, "getType", Chest.Type.LEFT).hasMultiplePositions())
        assertTrue(blockData(Chest::class.java, "getType", Chest.Type.RIGHT).hasMultiplePositions())
    }

    @Test
    fun readsPistonExtensionFromLiveBlockData() {
        assertFalse(blockData(Piston::class.java, "isExtended", false).hasMultiplePositions())
        assertTrue(blockData(Piston::class.java, "isExtended", true).hasMultiplePositions())
    }

    private fun blockData(
        type: Class<out BlockData>,
        property: String,
        value: Any,
    ): BlockData =
        Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { _, method, _ ->
            check(method.name == property) { "Unexpected block data call ${method.name}" }
            value
        } as BlockData
}

// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks.movement.journal

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import ru.h1karo.sharecontrol.core.blocks.BlockPosition
import ru.h1karo.sharecontrol.core.blocks.marks.BlockAttribution
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMark
import ru.h1karo.sharecontrol.core.context.WorldId
import java.util.UUID

internal class MovementIntentTest {
    private val source = BlockPosition(WorldId(UUID(0, 1)), x = -2, y = 10, z = 2)
    private val target = source.copy(x = -1)
    private val mark = BlockMark("stone", BlockAttribution(UUID(0, 2)), UUID(0, 3))
    private val stone = MovementIntent.State("minecraft:stone", mark)
    private val empty = MovementIntent.State("minecraft:air", null)
    private val head = MovementIntent.State("minecraft:piston_head[facing=east,short=false,type=normal]", null)
    private val intent =
        MovementIntent(
            before = mapOf(source to stone, target to empty),
            after = mapOf(source to head, target to stone),
        )

    @Test
    fun constructionAndCopyKeepOrderedSnapshotsAndActuatorIdentity() {
        val base = source.copy(x = -3)
        val closed = MovementIntent.State("minecraft:piston[extended=false,facing=east]", null)
        val open = MovementIntent.State("minecraft:piston[extended=true,facing=east]", null)
        val before = (intent.before + (base to closed)).toMutableMap()
        val after = (intent.after + (base to open)).toMutableMap()
        val push = MovementIntent(before = before, after = after)
        val copy = intent.copy(before = before, after = after)
        val encoded = MovementCodec.encode(push)
        before.clear()
        after[source] = empty
        after.remove(base)

        for (snapshot in listOf(push, copy)) {
            assertEquals(listOf(source, target, base), snapshot.before.keys.toList())
            assertEquals(listOf(source, target, base), snapshot.after.keys.toList())
            assertTrue(snapshot.extends(base = base, head = source))
            assertEquals(push, snapshot)
            assertEquals(push.hashCode(), snapshot.hashCode())
            assertArrayEquals(encoded, MovementCodec.encode(snapshot.copy()))
            assertThrows<UnsupportedOperationException> { (snapshot.before as MutableMap<*, *>).clear() }
            assertThrows<UnsupportedOperationException> { (snapshot.after as MutableMap<*, *>).clear() }
        }
    }
}

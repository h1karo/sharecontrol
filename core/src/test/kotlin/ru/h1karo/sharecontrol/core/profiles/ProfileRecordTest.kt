// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.core.profiles

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import ru.h1karo.sharecontrol.core.profiles.inventory.EffectSnapshot
import ru.h1karo.sharecontrol.core.profiles.inventory.InventorySnapshot
import ru.h1karo.sharecontrol.core.profiles.inventory.ItemData

internal class ProfileRecordTest {
    @Test
    fun ownsNullableSlotsItemBytesAndOrderedCollectionsOnConstructionAndCopy() {
        val bytes = byteArrayOf(7)
        val item = ItemData(bytes)
        val slots = mutableListOf(null, item, null)
        val snapshot = InventorySnapshot(slots, selectedSlot = 1, level = 0, progress = 0f, totalExperience = 0)
        val copied = InventorySnapshot.empty(3).copy(slots = slots, selectedSlot = 1)
        val inactive = linkedMapOf(ProfileMode.CREATIVE to snapshot, ProfileMode.SURVIVAL to copied)
        val speed =
            EffectSnapshot("speed", duration = -1, amplifier = 0, ambient = false, particles = true, icon = true)
        val effects = mutableListOf(speed, speed.copy(key = "luck"))
        val record = ProfileRecord(ProfileMode.ADVENTURE, 0, inactive, quarantineEffects = effects)
        val copy = record.copy(inactive = inactive, quarantineEffects = effects)
        val hash = record.hashCode()

        bytes[0] = 0
        item.bytes()[0] = 0
        slots.clear()
        inactive.clear()
        effects.clear()

        assertEquals(listOf(null, ItemData(byteArrayOf(7)), null), snapshot.slots)
        assertEquals(snapshot, copied)
        assertEquals(listOf(ProfileMode.CREATIVE, ProfileMode.SURVIVAL), record.inactive.keys.toList())
        assertEquals(listOf(speed, speed.copy(key = "luck")), record.quarantineEffects)
        assertEquals(record, copy)
        assertEquals(hash, copy.hashCode())
    }

    @Test
    fun checksGenerationAndSpectatorResourcesWithoutCountingTheSelectedSlot() {
        val empty = InventorySnapshot.empty(9)
        val spectator = empty.copy(selectedSlot = 8)
        val record = ProfileRules.bootstrap(ProfileMode.SURVIVAL, empty, emptyList())
        val pending =
            ProfileTransition(
                generation = Long.MAX_VALUE,
                source = ProfileMode.SURVIVAL,
                target = ProfileMode.SPECTATOR,
                phase = ProfileTransition.Phase.PREPARED,
                sourceSnapshot = empty,
                targetSnapshot = spectator,
            )
        val last = record.copy(generation = Long.MAX_VALUE - 1, transition = pending)

        assertTrue(last.isValid())
        assertTrue(last.copy(generation = Long.MAX_VALUE, transition = null).isValid())
        val overflow = pending.copy(generation = Long.MIN_VALUE)
        assertFalse(last.copy(generation = Long.MAX_VALUE, transition = overflow).isValid())
        assertFalse(record.copy(generation = -1).isValid())
        assertFalse(record.copy(transition = pending).isValid())
        assertFalse(last.copy(transition = pending.copy(targetSnapshot = spectator.copy(level = 1))).isValid())
        assertFalse(last.copy(transition = pending.copy(sourceSnapshot = InventorySnapshot.empty(8))).isValid())
    }

    @Test
    fun quarantineRequiresInitialSpectatorData() {
        val empty = InventorySnapshot.empty(9)
        val record = ProfileRules.bootstrap(ProfileMode.SPECTATOR, empty.copy(level = 1), emptyList())

        assertTrue(record.isValid())
        assertFalse(record.copy(generation = 1).isValid())
        assertFalse(record.copy(quarantine = empty.copy(selectedSlot = 8)).isValid())
    }
}

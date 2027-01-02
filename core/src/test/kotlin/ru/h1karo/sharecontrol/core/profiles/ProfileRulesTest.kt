// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.core.profiles

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import ru.h1karo.sharecontrol.core.access.ActionAccessResult
import ru.h1karo.sharecontrol.core.access.ActionAccessResult.Denied.AccessDenialReason
import ru.h1karo.sharecontrol.core.context.WorldId
import ru.h1karo.sharecontrol.core.profiles.ProfileRules.Preparation
import ru.h1karo.sharecontrol.core.profiles.inventory.EffectSnapshot
import ru.h1karo.sharecontrol.core.profiles.inventory.InventorySnapshot
import ru.h1karo.sharecontrol.core.profiles.inventory.ItemData
import java.util.UUID

internal class ProfileRulesTest {
    private val world = WorldId.parse("a3bb189e-8bf9-3888-9912-ace4e6543002")
    private val empty = InventorySnapshot.empty(43)
    private val full =
        empty.copy(
            slots = List(empty.slots.size) { index -> if (index == 2) ItemData(byteArrayOf(1, 2)) else null },
            selectedSlot = 2,
            level = 12,
            progress = 0.25f,
            totalExperience = 12,
        )

    @Test
    fun swapsEveryDistinctModePairAndKeepsOnlyPlayableInactiveProfiles() {
        for (source in ProfileMode.entries) {
            for (target in ProfileMode.entries.filter { it != source }) {
                val snapshot = if (source == ProfileMode.SPECTATOR) empty else full
                val initial = ProfileRules.bootstrap(source, snapshot, emptyList())
                val pending = prepared(initial, target, snapshot)
                val transition = requireNotNull(pending.transition)

                assertEquals(source, pending.activeMode)
                assertEquals(initial.inactive, pending.inactive)
                assertEquals(snapshot, transition.sourceSnapshot)
                assertEquals(empty, transition.targetSnapshot)
                assertEquals(ProfileTransition.Phase.PREPARED, transition.phase)

                val applied = transition.copy(phase = ProfileTransition.Phase.APPLIED)
                val complete = ProfileRules.complete(pending.copy(transition = applied))
                assertEquals(target, complete.activeMode)
                assertEquals(1L, complete.generation)
                assertNull(complete.transition)
                assertNull(complete.inactive[target])
                assertNull(complete.inactive[ProfileMode.SPECTATOR])

                if (source != ProfileMode.SPECTATOR) {
                    assertEquals(full, complete.inactive[source])
                }
            }
        }
    }

    @Test
    fun eachModeUsesItsOwnPermissionAndOnlyPolicySurvivalCanBypassIt() {
        val denial = ActionAccessResult.Denied(AccessDenialReason.PERMISSION_NOT_GRANTED)
        val nodes = ProfileMode.entries.map { ProfilePermissions.forMode(it).node }
        assertEquals(ProfileMode.entries.size, nodes.toSet().size)

        for (mode in ProfileMode.entries) {
            assertTrue(ModeAdmission(world, mode, ActionAccessResult.Allowed, creativeAllowed = true).allowed())
            assertFalse(ModeAdmission(world, mode, denial, creativeAllowed = true).allowed())

            val forced = ModeAdmission(world, mode, denial, creativeAllowed = false, forceSurvival = true)
            assertEquals(mode == ProfileMode.SURVIVAL, forced.allowed())
        }

        val restrictedCreative =
            ModeAdmission(world, ProfileMode.CREATIVE, ActionAccessResult.Allowed, creativeAllowed = false)
        assertFalse(restrictedCreative.allowed())
    }

    @Test
    fun carriesInitialInventoryOnlyInTheLiveMode() {
        val initial = ProfileRules.bootstrap(ProfileMode.ADVENTURE, full, emptyList())

        assertEquals(ProfileMode.ADVENTURE, initial.activeMode)
        assertEquals(0L, initial.generation)
        assertEquals(mapOf(ProfileMode.SURVIVAL to empty, ProfileMode.CREATIVE to empty), initial.inactive)
        assertNull(initial.transition)
        assertNull(initial.quarantine)
    }

    @Test
    fun storesFirstSpectatorResourcesAndEffectsInQuarantine() {
        val effect =
            EffectSnapshot(
                "minecraft:speed",
                duration = 60,
                amplifier = 2,
                ambient = false,
                particles = true,
                icon = true,
            )
        val fromEffects = ProfileRules.bootstrap(ProfileMode.SPECTATOR, empty, listOf(effect))
        val fromInventory = ProfileRules.bootstrap(ProfileMode.SPECTATOR, full, emptyList())
        val emptySpectator = ProfileRules.bootstrap(ProfileMode.SPECTATOR, empty, emptyList())

        assertEquals(empty, fromEffects.quarantine)
        assertEquals(listOf(effect), fromEffects.quarantineEffects)
        assertEquals(full, fromInventory.quarantine)
        assertEquals(3, emptySpectator.inactive.size)
        assertTrue(emptySpectator.inactive.values.all { it == empty })
        assertNull(emptySpectator.quarantine)
    }

    @Test
    fun rejectsDuplicateForSamePlayerAndKeepsOtherPlayersIndependent() {
        val alice = UUID.fromString("b8bb189e-8bf9-3888-9912-ace4e6543002")
        val bob = UUID.fromString("c8bb189e-8bf9-3888-9912-ace4e6543002")
        val profiles =
            mutableMapOf(
                alice to ProfileRules.bootstrap(ProfileMode.SURVIVAL, full, emptyList()),
                bob to ProfileRules.bootstrap(ProfileMode.SURVIVAL, empty, emptyList()),
            )

        val pending = prepared(profiles.getValue(alice), ProfileMode.CREATIVE, full)
        profiles[alice] = pending

        val target = requireNotNull(ProfileRules.findTarget(pending, ProfileMode.ADVENTURE, full.slots.size))
        assertEquals(Preparation.Blocked, ProfileRules.prepare(profiles.getValue(alice), target, full))
        val other = prepared(profiles.getValue(bob), ProfileMode.ADVENTURE, empty)
        assertEquals(ProfileMode.ADVENTURE, other.transition?.target)
        assertEquals(full, profiles.getValue(alice).transition?.sourceSnapshot)
        assertNull(profiles.getValue(bob).transition)
    }

    @Test
    fun rejectsUnmatchedTargetWithoutChangingTheSource() {
        val initial = ProfileRules.bootstrap(ProfileMode.SURVIVAL, full, emptyList())
        val changed = initial.copy(inactive = initial.inactive + (ProfileMode.CREATIVE to full))
        val target = requireNotNull(ProfileRules.findTarget(changed, ProfileMode.CREATIVE, full.slots.size))
        assertEquals(Preparation.TargetChanged, ProfileRules.prepare(initial, target, full))
        assertEquals(ProfileMode.SURVIVAL, initial.activeMode)
        assertEquals(empty, initial.inactive[ProfileMode.CREATIVE])
        assertNull(initial.transition)
    }

    @Test
    fun rejectsExhaustionAndCannotCompleteAnUnappliedOrForeignGeneration() {
        val initial = ProfileRules.bootstrap(ProfileMode.SURVIVAL, full, emptyList())
        val exhausted = initial.copy(generation = Long.MAX_VALUE)
        val target = requireNotNull(ProfileRules.findTarget(exhausted, ProfileMode.CREATIVE, full.slots.size))
        assertEquals(Preparation.Exhausted, ProfileRules.prepare(exhausted, target, full))

        val pending = prepared(initial, ProfileMode.CREATIVE, full)
        val applied = requireNotNull(pending.transition).copy(phase = ProfileTransition.Phase.APPLIED)
        assertThrows(IllegalArgumentException::class.java) { ProfileRules.complete(pending) }
        val foreign = pending.copy(generation = 1, transition = applied)
        assertThrows(IllegalArgumentException::class.java) { ProfileRules.complete(foreign) }
    }

    private fun prepared(
        record: ProfileRecord,
        mode: ProfileMode,
        source: InventorySnapshot,
    ): ProfileRecord {
        val target = requireNotNull(ProfileRules.findTarget(record, mode, source.slots.size))
        val decision = ProfileRules.prepare(record, target, source)
        return assertInstanceOf(Preparation.Prepared::class.java, decision).record
    }
}

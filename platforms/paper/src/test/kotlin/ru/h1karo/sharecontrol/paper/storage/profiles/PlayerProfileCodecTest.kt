// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.storage.profiles

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import ru.h1karo.sharecontrol.core.profiles.ProfileMode
import ru.h1karo.sharecontrol.core.profiles.ProfileRecord
import ru.h1karo.sharecontrol.core.profiles.ProfileTransition
import ru.h1karo.sharecontrol.core.profiles.inventory.EffectSnapshot
import ru.h1karo.sharecontrol.core.profiles.inventory.InventorySnapshot
import ru.h1karo.sharecontrol.core.profiles.inventory.ItemData

internal class PlayerProfileCodecTest {
    @Test
    fun readsAndWritesVersionOneWithAnEffectOnlySpectatorQuarantine() {
        val empty = InventorySnapshot.empty(1)
        val effect = EffectSnapshot("é", duration = -1, amplifier = 1, ambient = false, particles = true, icon = true)
        val record =
            ProfileRecord(
                activeMode = ProfileMode.SPECTATOR,
                generation = 0,
                inactive =
                    mapOf(
                        ProfileMode.ADVENTURE to empty,
                        ProfileMode.SURVIVAL to empty,
                        ProfileMode.CREATIVE to empty,
                    ),
                quarantine = empty.copy(selectedSlot = 8),
                quarantineEffects = listOf(effect),
            )
        val expected = spectatorBytes("c3a9")

        assertEquals(PlayerProfileCodec.DecodeResult.Decoded(record), PlayerProfileCodec.decode(expected))
        assertArrayEquals(expected, PlayerProfileCodec.encode(record))

        val alternate = record.copy(quarantineEffects = listOf(effect.copy(ambient = true, icon = false)))
        val flags = spectatorBytes("c3a9", flags = "010100")
        assertEquals(PlayerProfileCodec.DecodeResult.Decoded(alternate), PlayerProfileCodec.decode(flags))
        assertArrayEquals(flags, PlayerProfileCodec.encode(alternate))

        assertThrows(IllegalArgumentException::class.java) { PlayerProfileCodec.encode(record.copy(quarantine = null)) }
    }

    @Test
    fun rejectsInvalidAndIncompleteUtf8InsideACompleteEffectField() {
        for (key in listOf("c328", "e282")) {
            assertEquals(PlayerProfileCodec.DecodeResult.Malformed, PlayerProfileCodec.decode(spectatorBytes(key)))
        }
    }

    @Test
    fun appliesRecordAndSignedEffectBoundsWhenReadingVersionOne() {
        val saved = spectatorBytes("c3a9")
        val pastBootstrap = saved.copyOf().also { it[16] = 1 }
        val invalidDuration = saved.copyOf().also { it[it.size - 8] = -2 }
        val negativeAmplifier = saved.copyOf().also { it[it.size - 7] = -1 }

        assertEquals(PlayerProfileCodec.DecodeResult.Malformed, PlayerProfileCodec.decode(pastBootstrap))
        assertEquals(PlayerProfileCodec.DecodeResult.Malformed, PlayerProfileCodec.decode(invalidDuration))
        assertEquals(PlayerProfileCodec.DecodeResult.Malformed, PlayerProfileCodec.decode(negativeAmplifier))
    }

    @Test
    fun rejectsNonBooleanEffectFlags() {
        for (flags in listOf("020101", "000201", "000102")) {
            val encoded = spectatorBytes("c3a9", flags)
            assertEquals(PlayerProfileCodec.DecodeResult.Malformed, PlayerProfileCodec.decode(encoded))
        }
    }

    private fun spectatorBytes(
        key: String,
        flags: String = "000101",
    ): ByteArray {
        val header = "534350460000000103000000000000000003"
        val empty = "010001ffffffff00000000000000000000000000"
        val profiles = "00$empty" + "01$empty" + "02$empty"
        val quarantine = "010001ffffffff08000000000000000000000000"
        val effects = "010002" + key + "ffffffff00000001" + flags
        return (header + profiles + "00" + quarantine + effects).hexToByteArray()
    }

    @Test
    fun preservesEmptySlotsItemsExperienceAndPendingTransition() {
        val source = snapshot(itemAt = 3, experience = 391)
        val creative = snapshot(itemAt = 35, experience = 7).copy(progress = 1f)
        val adventure = InventorySnapshot.empty(43)
        val record =
            ProfileRecord(
                activeMode = ProfileMode.SURVIVAL,
                generation = 8,
                inactive = mapOf(ProfileMode.CREATIVE to creative, ProfileMode.ADVENTURE to adventure),
                transition =
                    ProfileTransition(
                        generation = 9,
                        source = ProfileMode.SURVIVAL,
                        target = ProfileMode.CREATIVE,
                        phase = ProfileTransition.Phase.APPLIED,
                        sourceSnapshot = source,
                        targetSnapshot = creative,
                    ),
            )

        val decoded = PlayerProfileCodec.decode(PlayerProfileCodec.encode(record))

        assertEquals(PlayerProfileCodec.DecodeResult.Decoded(record), decoded)
    }

    @Test
    fun preservesFirstSpectatorQuarantineAndEffects() {
        val effect =
            EffectSnapshot(
                "minecraft:speed",
                duration = -1,
                amplifier = 1,
                ambient = false,
                particles = true,
                icon = true,
            )
        val record =
            ProfileRecord(
                activeMode = ProfileMode.SPECTATOR,
                generation = 0,
                inactive =
                    mapOf(
                        ProfileMode.SURVIVAL to InventorySnapshot.empty(43),
                        ProfileMode.CREATIVE to InventorySnapshot.empty(43),
                        ProfileMode.ADVENTURE to InventorySnapshot.empty(43),
                    ),
                quarantine = snapshot(itemAt = 0, experience = 12),
                quarantineEffects = listOf(effect),
            )

        val encoded = PlayerProfileCodec.encode(record)
        assertEquals(PlayerProfileCodec.DecodeResult.Decoded(record), PlayerProfileCodec.decode(encoded))
    }

    @Test
    fun reportsUnknownVersionsAndLeavesMalformedRecordsUninterpreted() {
        val valid =
            PlayerProfileCodec.encode(
                ProfileRecord(
                    activeMode = ProfileMode.SURVIVAL,
                    generation = 0,
                    inactive =
                        mapOf(
                            ProfileMode.CREATIVE to InventorySnapshot.empty(43),
                            ProfileMode.ADVENTURE to InventorySnapshot.empty(43),
                        ),
                ),
            )
        val unknownVersion = valid.copyOf().also { it[7] = 2 }

        assertEquals(PlayerProfileCodec.DecodeResult.UnsupportedVersion, PlayerProfileCodec.decode(unknownVersion))
        assertEquals(PlayerProfileCodec.DecodeResult.Malformed, PlayerProfileCodec.decode(valid + byteArrayOf(0)))
        assertEquals(PlayerProfileCodec.DecodeResult.Malformed, PlayerProfileCodec.decode(byteArrayOf(1, 2, 3)))
        assertEquals(
            PlayerProfileCodec.DecodeResult.Malformed,
            PlayerProfileCodec.decode(ByteArray(PlayerProfileCodec.MAX_RECORD_BYTES + 1)),
        )
    }

    @Test
    fun rejectsInvalidProfileSetsAndOversizedItemsBeforeEncoding() {
        val missingAdventure =
            ProfileRecord(
                activeMode = ProfileMode.SURVIVAL,
                generation = 0,
                inactive = mapOf(ProfileMode.CREATIVE to InventorySnapshot.empty(43)),
            )
        val tooLargeItem = snapshot(itemAt = 0, experience = 0, itemSize = 300 * 1024)

        assertThrows(IllegalArgumentException::class.java) { PlayerProfileCodec.encode(missingAdventure) }
        assertThrows(IllegalArgumentException::class.java) {
            PlayerProfileCodec.encode(
                ProfileRecord(
                    activeMode = ProfileMode.SURVIVAL,
                    generation = 0,
                    inactive =
                        mapOf(
                            ProfileMode.CREATIVE to tooLargeItem,
                            ProfileMode.ADVENTURE to InventorySnapshot.empty(43),
                        ),
                ),
            )
        }
    }

    @Test
    fun refusesJournalTargetsThatDifferFromTheSavedInactiveProfile() {
        val savedCreative = snapshot(itemAt = 12, experience = 41)
        val transition =
            ProfileTransition(
                generation = 1,
                source = ProfileMode.SURVIVAL,
                target = ProfileMode.CREATIVE,
                phase = ProfileTransition.Phase.PREPARED,
                sourceSnapshot = InventorySnapshot.empty(43),
                targetSnapshot = InventorySnapshot.empty(43),
            )
        val record =
            ProfileRecord(
                activeMode = ProfileMode.SURVIVAL,
                generation = 0,
                inactive =
                    mapOf(
                        ProfileMode.CREATIVE to savedCreative,
                        ProfileMode.ADVENTURE to InventorySnapshot.empty(43),
                    ),
                transition = transition,
            )

        assertThrows(IllegalArgumentException::class.java) { PlayerProfileCodec.encode(record) }
    }

    @Test
    fun emptySlotsSurviveAnIndependentByteComparison() {
        val encoded =
            PlayerProfileCodec.encode(
                ProfileRecord(
                    activeMode = ProfileMode.SPECTATOR,
                    generation = 2,
                    inactive =
                        mapOf(
                            ProfileMode.SURVIVAL to snapshot(itemAt = 9, experience = 0),
                            ProfileMode.CREATIVE to InventorySnapshot.empty(43),
                            ProfileMode.ADVENTURE to InventorySnapshot.empty(43),
                        ),
                ),
            )

        val decoded = PlayerProfileCodec.decode(encoded) as PlayerProfileCodec.DecodeResult.Decoded
        val slots =
            decoded.record.inactive
                .getValue(ProfileMode.SURVIVAL)
                .slots
        assertArrayEquals(byteArrayOf(1, 7, 9), slots[9]?.bytes())
        assertEquals(42, slots.count { it == null })
    }

    private fun snapshot(
        itemAt: Int,
        experience: Int,
        itemSize: Int = 3,
    ): InventorySnapshot {
        val itemBytes =
            ByteArray(itemSize).also { bytes ->
                bytes[0] = 1
                if (itemSize > 1) {
                    bytes[1] = 7
                }

                if (itemSize > 2) {
                    bytes[2] = 9
                }
            }
        val slots = MutableList<ItemData?>(43) { null }
        slots[itemAt] = ItemData(itemBytes)

        return InventorySnapshot(slots, selectedSlot = 4, level = 17, progress = 0.75f, totalExperience = experience)
    }
}

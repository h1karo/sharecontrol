// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.storage.profiles

import ru.h1karo.sharecontrol.core.profiles.EffectSnapshot
import ru.h1karo.sharecontrol.core.profiles.InventorySnapshot
import ru.h1karo.sharecontrol.core.profiles.ItemData
import ru.h1karo.sharecontrol.core.profiles.ProfileMode
import ru.h1karo.sharecontrol.core.profiles.ProfileRecord
import ru.h1karo.sharecontrol.core.profiles.ProfileTransition
import ru.h1karo.sharecontrol.core.profiles.TransitionPhase
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets

/** Versioned, bounded representation of the Paper player profile record. */
@Suppress("TooManyFunctions")
internal object PlayerProfileCodec {
    const val MAX_RECORD_BYTES = 1024 * 1024
    private const val MAGIC = 0x53435046
    private const val VERSION = 1
    private const val MAX_SLOTS = 128
    private const val MAX_ITEM_BYTES = 256 * 1024
    private const val MAX_EFFECTS = 64
    private const val MAX_EFFECT_KEY_BYTES = 256

    fun encode(record: ProfileRecord): ByteArray {
        require(isValid(record)) { "Invalid player profile record" }

        val output = BoundedByteArrayOutputStream(MAX_RECORD_BYTES)
        DataOutputStream(output).use { data ->
            data.writeInt(MAGIC)
            data.writeInt(VERSION)
            data.writeByte(modeId(record.activeMode))
            data.writeLong(record.generation)
            writeProfiles(data, record.inactive)
            writeTransition(data, record.transition)
            writeSnapshot(data, record.quarantine)
            writeEffects(data, record.quarantineEffects)
        }

        val encoded = output.toByteArray()
        require(encoded.size <= MAX_RECORD_BYTES) { "Player profile record exceeds its storage limit" }
        return encoded
    }

    fun decode(encoded: ByteArray): DecodeResult {
        if (encoded.size > MAX_RECORD_BYTES) {
            return DecodeResult.Malformed
        }

        return try {
            decodeRecord(encoded)
        } catch (_: IOException) {
            DecodeResult.Malformed
        } catch (_: IllegalArgumentException) {
            DecodeResult.Malformed
        } catch (_: IndexOutOfBoundsException) {
            DecodeResult.Malformed
        }
    }

    private fun decodeRecord(encoded: ByteArray): DecodeResult =
        DataInputStream(ByteArrayInputStream(encoded)).use { data ->
            if (data.readInt() != MAGIC) {
                DecodeResult.Malformed
            } else if (data.readInt() != VERSION) {
                DecodeResult.UnsupportedVersion
            } else {
                val record =
                    ProfileRecord(
                        activeMode = readMode(data.readUnsignedByte()),
                        generation = data.readLong(),
                        inactive = readProfiles(data),
                        transition = readTransition(data),
                        quarantine = readSnapshot(data),
                        quarantineEffects = readEffects(data),
                    )

                if (data.available() != 0 || !isValid(record)) {
                    DecodeResult.Malformed
                } else {
                    DecodeResult.Decoded(record)
                }
            }
        }

    private fun writeProfiles(
        data: DataOutputStream,
        profiles: Map<ProfileMode, InventorySnapshot>,
    ) {
        require(profiles.size <= PLAYABLE_MODES.size) { "Too many stored player profiles" }
        data.writeByte(profiles.size)
        profiles.entries
            .sortedBy { modeId(it.key) }
            .forEach { (mode, snapshot) ->
                require(mode in PLAYABLE_MODES) { "Spectator cannot have an inventory profile" }
                data.writeByte(modeId(mode))
                writeSnapshot(data, snapshot)
            }
    }

    private fun readProfiles(data: DataInputStream): Map<ProfileMode, InventorySnapshot> {
        val count = data.readUnsignedByte()
        require(count <= PLAYABLE_MODES.size) { "Too many stored player profiles" }

        val profiles = LinkedHashMap<ProfileMode, InventorySnapshot>(count)
        repeat(count) {
            val mode = readMode(data.readUnsignedByte())
            require(mode in PLAYABLE_MODES) { "Spectator cannot have an inventory profile" }
            require(!profiles.containsKey(mode)) { "Duplicate player profile" }
            profiles[mode] = readSnapshot(data) ?: throw IllegalArgumentException("Missing profile snapshot")
        }
        return profiles
    }

    private fun writeTransition(
        data: DataOutputStream,
        transition: ProfileTransition?,
    ) {
        data.writeBoolean(transition != null)
        if (transition == null) {
            return
        }

        require(transition.source in ALL_MODES && transition.target in ALL_MODES)
        require(transition.source != transition.target)
        data.writeLong(transition.generation)
        data.writeByte(modeId(transition.source))
        data.writeByte(modeId(transition.target))
        data.writeByte(phaseId(transition.phase))
        writeSnapshot(data, transition.sourceSnapshot)
        writeSnapshot(data, transition.targetSnapshot)
    }

    private fun readTransition(data: DataInputStream): ProfileTransition? {
        if (!data.readStrictBoolean()) {
            return null
        }

        val generation = data.readLong()
        val source = readMode(data.readUnsignedByte())
        val target = readMode(data.readUnsignedByte())
        val phase = readPhase(data.readUnsignedByte())
        require(source in ALL_MODES && target in ALL_MODES && source != target)
        val sourceSnapshot = readSnapshot(data) ?: throw IllegalArgumentException("Missing source snapshot")
        val targetSnapshot = readSnapshot(data) ?: throw IllegalArgumentException("Missing target snapshot")

        return ProfileTransition(generation, source, target, phase, sourceSnapshot, targetSnapshot)
    }

    private fun writeSnapshot(
        data: DataOutputStream,
        snapshot: InventorySnapshot?,
    ) {
        data.writeBoolean(snapshot != null)
        if (snapshot == null) {
            return
        }

        require(snapshot.slots.size <= MAX_SLOTS) { "Too many inventory slots" }
        require(snapshot.selectedSlot in 0 until HOTBAR_SLOTS) { "Invalid selected inventory slot" }
        require(snapshot.level >= 0 && snapshot.totalExperience >= 0)
        require(snapshot.progress.isFinite() && snapshot.progress >= 0.0f && snapshot.progress < 1.0f)
        data.writeShort(snapshot.slots.size)
        snapshot.slots.forEach { item ->
            if (item == null) {
                data.writeInt(NO_ITEM)
            } else {
                val bytes = item.bytes()
                require(bytes.isNotEmpty() && bytes.size <= MAX_ITEM_BYTES) { "Invalid serialized item size" }
                data.writeInt(bytes.size)
                data.write(bytes)
            }
        }
        data.writeByte(snapshot.selectedSlot)
        data.writeInt(snapshot.level)
        data.writeFloat(snapshot.progress)
        data.writeInt(snapshot.totalExperience)
    }

    private fun readSnapshot(data: DataInputStream): InventorySnapshot? {
        if (!data.readStrictBoolean()) {
            return null
        }

        val slotCount = data.readUnsignedShort()
        require(slotCount <= MAX_SLOTS) { "Too many inventory slots" }
        val slots = ArrayList<ItemData?>(slotCount)
        repeat(slotCount) {
            val itemSize = data.readInt()
            when {
                itemSize == NO_ITEM -> slots.add(null)
                itemSize !in 1..MAX_ITEM_BYTES -> throw IllegalArgumentException("Invalid serialized item size")
                else -> slots.add(ItemData(data.readNBytesExact(itemSize)))
            }
        }

        val selectedSlot = data.readUnsignedByte()
        val level = data.readInt()
        val progress = data.readFloat()
        val totalExperience = data.readInt()
        require(selectedSlot in 0 until HOTBAR_SLOTS && level >= 0 && totalExperience >= 0)
        require(progress.isFinite() && progress >= 0.0f && progress < 1.0f)

        return InventorySnapshot(slots, selectedSlot, level, progress, totalExperience)
    }

    private fun writeEffects(
        data: DataOutputStream,
        effects: List<EffectSnapshot>,
    ) {
        require(effects.size <= MAX_EFFECTS) { "Too many saved potion effects" }
        data.writeByte(effects.size)
        effects.forEach { effect ->
            val keyBytes = effect.key.toByteArray(StandardCharsets.UTF_8)
            require(keyBytes.isNotEmpty() && keyBytes.size <= MAX_EFFECT_KEY_BYTES)
            require(effect.duration >= INFINITE_EFFECT_DURATION && effect.amplifier >= 0)
            data.writeShort(keyBytes.size)
            data.write(keyBytes)
            data.writeInt(effect.duration)
            data.writeInt(effect.amplifier)
            data.writeBoolean(effect.ambient)
            data.writeBoolean(effect.particles)
            data.writeBoolean(effect.icon)
        }
    }

    private fun readEffects(data: DataInputStream): List<EffectSnapshot> {
        val count = data.readUnsignedByte()
        require(count <= MAX_EFFECTS) { "Too many saved potion effects" }

        return List(count) {
            val keySize = data.readUnsignedShort()
            require(keySize in 1..MAX_EFFECT_KEY_BYTES)
            val key = decodeUtf8(data.readNBytesExact(keySize)) ?: throw IllegalArgumentException("Invalid effect key")
            val duration = data.readInt()
            val amplifier = data.readInt()
            require(duration >= INFINITE_EFFECT_DURATION && amplifier >= 0)
            EffectSnapshot(
                key,
                duration,
                amplifier,
                data.readStrictBoolean(),
                data.readStrictBoolean(),
                data.readStrictBoolean(),
            )
        }
    }

    private fun isValid(record: ProfileRecord): Boolean =
        record.generation >= 0 &&
            hasExpectedProfiles(record) &&
            hasValidTransition(record) &&
            hasValidQuarantine(record) &&
            snapshotsHaveConsistentLengths(record)

    private fun hasExpectedProfiles(record: ProfileRecord): Boolean {
        val expected = PLAYABLE_MODES.filter { it != record.activeMode }.toSet()
        return record.inactive.keys == expected
    }

    private fun hasValidTransition(record: ProfileRecord): Boolean =
        record.transition?.let { transition ->
            record.generation < Long.MAX_VALUE &&
                transition.generation == record.generation + 1 &&
                transition.source == record.activeMode &&
                record.quarantine == null &&
                (transition.source != ProfileMode.SPECTATOR || !transition.sourceSnapshot.hasResources()) &&
                hasExpectedTarget(record, transition)
        } ?: true

    private fun hasValidQuarantine(record: ProfileRecord): Boolean {
        val quarantine = record.quarantine
        val containsSavedData = quarantine?.hasResources() == true || record.quarantineEffects.isNotEmpty()
        val savedDataIsScoped = quarantine != null || record.quarantineEffects.isEmpty()
        val isInitialSpectator =
            quarantine == null ||
                (record.activeMode == ProfileMode.SPECTATOR && record.generation == 0L && record.transition == null)

        return (quarantine == null || containsSavedData) && savedDataIsScoped && isInitialSpectator
    }

    private fun snapshotsHaveConsistentLengths(record: ProfileRecord): Boolean =
        snapshots(record).map { snapshot -> snapshot.slots.size }.distinct().size <= 1

    private fun hasExpectedTarget(
        record: ProfileRecord,
        transition: ProfileTransition,
    ): Boolean =
        when (transition.target) {
            ProfileMode.SPECTATOR -> !transition.targetSnapshot.hasResources()

            ProfileMode.SURVIVAL,
            ProfileMode.CREATIVE,
            ProfileMode.ADVENTURE,
            -> record.inactive[transition.target] == transition.targetSnapshot
        }

    private fun snapshots(record: ProfileRecord): List<InventorySnapshot> =
        buildList {
            addAll(record.inactive.values)
            record.transition?.let { transition ->
                add(transition.sourceSnapshot)
                add(transition.targetSnapshot)
            }
            record.quarantine?.let(::add)
        }

    private fun decodeUtf8(bytes: ByteArray): String? =
        try {
            StandardCharsets.UTF_8
                .newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
                .toString()
        } catch (_: CharacterCodingException) {
            null
        }

    private fun DataInputStream.readNBytesExact(size: Int): ByteArray {
        val bytes = ByteArray(size)
        readFully(bytes)
        return bytes
    }

    private fun DataInputStream.readStrictBoolean(): Boolean =
        when (val value = readUnsignedByte()) {
            0 -> false
            1 -> true
            else -> throw IllegalArgumentException("Invalid boolean value $value")
        }

    private class BoundedByteArrayOutputStream(
        private val maximumSize: Int,
    ) : ByteArrayOutputStream() {
        override fun write(value: Int) {
            require(size() < maximumSize) { "Player profile record exceeds its storage limit" }
            super.write(value)
        }

        override fun write(
            bytes: ByteArray,
            offset: Int,
            length: Int,
        ) {
            require(length <= maximumSize - size()) { "Player profile record exceeds its storage limit" }
            super.write(bytes, offset, length)
        }
    }

    private fun modeId(mode: ProfileMode): Int =
        when (mode) {
            ProfileMode.SURVIVAL -> SURVIVAL_ID
            ProfileMode.CREATIVE -> CREATIVE_ID
            ProfileMode.ADVENTURE -> ADVENTURE_ID
            ProfileMode.SPECTATOR -> SPECTATOR_ID
        }

    private fun readMode(id: Int): ProfileMode =
        when (id) {
            SURVIVAL_ID -> ProfileMode.SURVIVAL
            CREATIVE_ID -> ProfileMode.CREATIVE
            ADVENTURE_ID -> ProfileMode.ADVENTURE
            SPECTATOR_ID -> ProfileMode.SPECTATOR
            else -> throw IllegalArgumentException("Unknown profile mode")
        }

    private fun phaseId(phase: TransitionPhase): Int =
        when (phase) {
            TransitionPhase.PREPARED -> PREPARED_ID
            TransitionPhase.APPLIED -> APPLIED_ID
        }

    private fun readPhase(id: Int): TransitionPhase =
        when (id) {
            PREPARED_ID -> TransitionPhase.PREPARED
            APPLIED_ID -> TransitionPhase.APPLIED
            else -> throw IllegalArgumentException("Unknown transition phase")
        }

    sealed interface DecodeResult {
        data class Decoded(
            val record: ProfileRecord,
        ) : DecodeResult

        data object UnsupportedVersion : DecodeResult

        data object Malformed : DecodeResult
    }

    private val ALL_MODES = ProfileMode.entries.toSet()
    private val PLAYABLE_MODES = setOf(ProfileMode.SURVIVAL, ProfileMode.CREATIVE, ProfileMode.ADVENTURE)
    private const val NO_ITEM = -1
    private const val HOTBAR_SLOTS = 9
    private const val SURVIVAL_ID = 0
    private const val CREATIVE_ID = 1
    private const val ADVENTURE_ID = 2
    private const val SPECTATOR_ID = 3
    private const val PREPARED_ID = 0
    private const val APPLIED_ID = 1
    private const val INFINITE_EFFECT_DURATION = -1
}

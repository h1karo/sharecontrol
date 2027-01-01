// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.storage.saves

import net.kyori.adventure.nbt.ByteArrayBinaryTag
import net.kyori.adventure.nbt.CompoundBinaryTag
import org.bukkit.NamespacedKey

/** Immutable evidence from one primary save. An unavailable file cannot establish marker absence. */
internal class SavedPlayerEvidence(
    private val player: CompoundBinaryTag?,
    val failure: Exception? = null,
) {
    /** Only an absent primary file permits a first save without inspecting existing markers. */
    val absent: Boolean get() = player == null && failure == null

    fun contains(
        key: NamespacedKey,
        expected: ByteArray,
    ): Boolean {
        val actual = marker(key) as? SavedMarker.Available
        return actual?.bytes?.contentEquals(expected) == true
    }

    fun containsAll(expected: Map<NamespacedKey, ByteArray>): Boolean {
        val values = player?.get("BukkitValues") as? CompoundBinaryTag ?: return false
        return expected.all { (key, bytes) ->
            val marker = values.get(key.toString()) as? ByteArrayBinaryTag
            marker != null && marker.value().contentEquals(bytes)
        }
    }

    fun marker(key: NamespacedKey): SavedMarker {
        val data = player ?: return SavedMarker.Unavailable
        return when (val values = data.get("BukkitValues")) {
            null -> SavedMarker.Missing
            is CompoundBinaryTag -> readMarker(values, key)
            else -> SavedMarker.Unavailable
        }
    }

    private fun readMarker(
        values: CompoundBinaryTag,
        key: NamespacedKey,
    ): SavedMarker =
        when (val marker = values.get(key.toString())) {
            null -> SavedMarker.Missing
            is ByteArrayBinaryTag -> SavedMarker.Available(marker.value())
            else -> SavedMarker.Unavailable
        }

    sealed interface SavedMarker {
        data object Missing : SavedMarker

        class Available(
            val bytes: ByteArray,
        ) : SavedMarker

        data object Unavailable : SavedMarker
    }
}

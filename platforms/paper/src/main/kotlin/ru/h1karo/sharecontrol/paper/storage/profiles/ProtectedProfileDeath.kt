// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.storage.profiles

import org.bukkit.NamespacedKey
import org.bukkit.entity.Player
import org.bukkit.persistence.PersistentDataType

private val protectedProfileDeath = requireNotNull(NamespacedKey.fromString("sharecontrol:profiles_protected_death"))
private const val PROTECTED_EXPERIENCE_FIELDS = 3

internal fun Player.hasProtectedProfileDeath(): Boolean = persistentDataContainer.has(protectedProfileDeath)

internal fun Player.retainProtectedProfileExperience() {
    persistentDataContainer.set(
        protectedProfileDeath,
        PersistentDataType.INTEGER_ARRAY,
        intArrayOf(level, exp.toRawBits(), totalExperience),
    )
}

/**
 * Restore all three experience fields when a marker exists, leaving removal to the caller.
 * @throws InvalidProtectedExperienceException for a malformed marker before any player field is changed.
 */
internal fun Player.restoreProtectedProfileExperience() {
    if (!hasProtectedProfileDeath()) {
        return
    }

    val experience =
        persistentDataContainer
            .takeIf { it.has(protectedProfileDeath, PersistentDataType.INTEGER_ARRAY) }
            ?.get(protectedProfileDeath, PersistentDataType.INTEGER_ARRAY)
            ?.takeIf { it.size == PROTECTED_EXPERIENCE_FIELDS }
            ?: throw InvalidProtectedExperienceException()
    val (savedLevel, progressBits, savedTotal) = experience
    val progress = Float.fromBits(progressBits)
    if (savedLevel < 0 || progress !in 0f..1f || savedTotal < 0) {
        throw InvalidProtectedExperienceException()
    }

    level = savedLevel
    exp = progress
    totalExperience = savedTotal
}

/**
 * For a living player with an interrupted respawn, remove the marker only after restoring experience.
 * @throws InvalidProtectedExperienceException when the saved marker cannot be applied.
 */
internal fun Player.recoverInterruptedProfileRespawn() {
    if (isDead || !hasProtectedProfileDeath()) {
        return
    }

    restoreProtectedProfileExperience()
    clearProtectedProfileDeath()
}

internal fun Player.clearProtectedProfileDeath() {
    persistentDataContainer.remove(protectedProfileDeath)
}

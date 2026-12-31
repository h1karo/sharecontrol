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

internal fun Player.restoreProtectedProfileExperience(): Boolean {
    if (!hasProtectedProfileDeath()) {
        return true
    }

    val experience =
        persistentDataContainer
            .takeIf { it.has(protectedProfileDeath, PersistentDataType.INTEGER_ARRAY) }
            ?.get(protectedProfileDeath, PersistentDataType.INTEGER_ARRAY)
            ?.takeIf { it.size == PROTECTED_EXPERIENCE_FIELDS }
    return experience != null && applyProtectedExperience(experience)
}

private fun Player.applyProtectedExperience(experience: IntArray): Boolean {
    val (savedLevel, progressBits, savedTotal) = experience
    val progress = Float.fromBits(progressBits)
    val valid = savedLevel >= 0 && progress in 0f..1f && savedTotal >= 0
    if (valid) {
        level = savedLevel
        exp = progress
        totalExperience = savedTotal
    }

    return valid
}

internal fun Player.recoverInterruptedProfileRespawn(): Boolean {
    if (isDead || !hasProtectedProfileDeath()) {
        return true
    }

    val restored = restoreProtectedProfileExperience()
    if (restored) {
        clearProtectedProfileDeath()
    }

    return restored
}

internal fun Player.clearProtectedProfileDeath() {
    persistentDataContainer.remove(protectedProfileDeath)
}

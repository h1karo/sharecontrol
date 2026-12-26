// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.profiles

import com.destroystokyo.paper.event.player.PlayerPostRespawnEvent
import com.google.inject.Inject
import org.bukkit.NamespacedKey
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.entity.EntityPotionEffectEvent
import org.bukkit.event.entity.EntityResurrectEvent
import org.bukkit.event.entity.PlayerDeathEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.event.player.PlayerRespawnEvent
import org.bukkit.persistence.PersistentDataType
import org.bukkit.potion.PotionEffect
import java.util.IdentityHashMap

internal class ProfileDeathListener
    @Inject
    constructor(
        private val profiles: ProfileCoordinator,
        private val modeListener: ProfileModeListener,
        private val actions: ProfileActionGuard,
        private val temporaryItems: ProfileTemporaryItems,
    ) : Listener {
        private val retainedEffects = IdentityHashMap<Player, List<PotionEffect>>()

        @EventHandler(priority = EventPriority.MONITOR)
        fun onResurrect(event: EntityResurrectEvent) {
            actions.veto(event.entity as? Player, event)
        }

        @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
        fun onDeath(event: PlayerDeathEvent) {
            if (actions.blocks(event.entity)) preserveProfile(event)
        }

        @EventHandler(priority = EventPriority.MONITOR)
        fun onDeathConfirmed(event: PlayerDeathEvent) {
            val player = event.entity
            if (!event.isCancelled && actions.blocks(player)) {
                preserveProfile(event)
                val state = profiles.state(player.uniqueId)
                val alreadyProtected = player.hasProtectedProfileDeath()
                if (!alreadyProtected) {
                    player.retainProtectedProfileExperience()
                }

                if (!temporaryItems.retain(player, state.activeMode.takeIf { state.usableProfile })) {
                    if (!alreadyProtected) {
                        player.persistentDataContainer.remove(protectedProfileDeath)
                    }
                    event.isCancelled = true
                    return
                }

                retainedEffects[player] = player.activePotionEffects.toList()
            } else {
                if (!event.isCancelled) player.persistentDataContainer.remove(protectedProfileDeath)
                retainedEffects.remove(player)
            }
        }

        private fun preserveProfile(event: PlayerDeathEvent) {
            event.keepInventory = true
            event.keepLevel = true
            event.setShouldDropExperience(false)
            event.droppedExp = 0
            event.drops.clear()
            event.itemsToKeep.clear()
        }

        @EventHandler(priority = EventPriority.MONITOR)
        fun onDeathEffectRemoval(event: EntityPotionEffectEvent) {
            // Paper resets effects with cause DEATH before post-respawn. Preserve the existing instances.
            val player = event.entity as? Player ?: return
            if (event.cause == EntityPotionEffectEvent.Cause.DEATH && player.hasProtectedProfileDeath()) {
                event.isCancelled = true
            }
        }

        @EventHandler(priority = EventPriority.LOWEST)
        fun beforeRespawn(event: PlayerRespawnEvent) {
            val player = event.player
            if (event.respawnReason == PlayerRespawnEvent.RespawnReason.END_PORTAL) return

            profiles.beginRespawn(player)
            if (player.hasProtectedProfileDeath()) {
                retainedEffects.putIfAbsent(player, player.activePotionEffects.toList())
            }
        }

        @EventHandler(priority = EventPriority.LOWEST)
        fun onRespawn(event: PlayerPostRespawnEvent) {
            val player = event.player
            val effects = retainedEffects.remove(player).orEmpty()
            if (event.respawnReason == PlayerRespawnEvent.RespawnReason.END_PORTAL) {
                modeListener.onRespawnReady(player)
                return
            }

            if (player.restoreProtectedProfileExperience()) {
                // Reapply an effect only when respawn removed its live instance.
                for (effect in effects) {
                    if (!player.hasPotionEffect(effect.type)) {
                        player.addPotionEffect(effect)
                    }
                }
                player.persistentDataContainer.remove(protectedProfileDeath)
            }

            profiles.completeRespawn(player)
            modeListener.onRespawnReady(player)
        }

        @EventHandler(priority = EventPriority.MONITOR)
        fun onQuit(event: PlayerQuitEvent) {
            retainedEffects.remove(event.player)
        }
    }

private val protectedProfileDeath = requireNotNull(NamespacedKey.fromString("sharecontrol:profiles_protected_death"))
private const val PROTECTED_EXPERIENCE_FIELDS = 3

internal fun Player.hasProtectedProfileDeath(): Boolean = persistentDataContainer.has(protectedProfileDeath)

private fun Player.retainProtectedProfileExperience() {
    persistentDataContainer.set(
        protectedProfileDeath,
        PersistentDataType.INTEGER_ARRAY,
        intArrayOf(level, exp.toRawBits(), totalExperience),
    )
}

private fun Player.restoreProtectedProfileExperience(): Boolean {
    if (!hasProtectedProfileDeath()) return true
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
    if (isDead || !hasProtectedProfileDeath()) return true
    return restoreProtectedProfileExperience().also { restored ->
        if (restored) persistentDataContainer.remove(protectedProfileDeath)
    }
}

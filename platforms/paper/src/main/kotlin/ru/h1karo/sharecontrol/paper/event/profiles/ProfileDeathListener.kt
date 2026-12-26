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
    ) : Listener {
        private val retainedEffects = IdentityHashMap<Player, List<PotionEffect>>()
        private val retainedExperience = IdentityHashMap<Player, Experience>()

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
                player.persistentDataContainer.set(protectedProfileDeath, PersistentDataType.BYTE, 1.toByte())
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
            if (event.cause == EntityPotionEffectEvent.Cause.DEATH &&
                (player.hasProtectedProfileDeath() || actions.blocks(player))
            ) {
                event.isCancelled = true
            }
        }

        @EventHandler(priority = EventPriority.MONITOR)
        fun beforeRespawn(event: PlayerRespawnEvent) {
            val player = event.player
            if (event.respawnReason != PlayerRespawnEvent.RespawnReason.END_PORTAL &&
                player.hasProtectedProfileDeath()
            ) {
                // Paper reloads the XP before respawn but forgets the transient keepLevel flag.
                retainedExperience[player] = Experience(player.level, player.exp, player.totalExperience)
                retainedEffects.putIfAbsent(player, player.activePotionEffects.toList())
            }
        }

        @EventHandler(priority = EventPriority.LOWEST)
        fun onRespawn(event: PlayerPostRespawnEvent) {
            val player = event.player
            val effects = retainedEffects.remove(player).orEmpty()
            val experience = retainedExperience.remove(player)
            if (event.respawnReason != PlayerRespawnEvent.RespawnReason.END_PORTAL) {
                experience?.restore(player)
                player.persistentDataContainer.remove(protectedProfileDeath)
                // Reapply an effect only when respawn removed its live instance.
                for (effect in effects) {
                    if (!player.hasPotionEffect(effect.type)) {
                        player.addPotionEffect(effect)
                    }
                }
            }

            profiles.finish(player)
            modeListener.enforceWorld(player)
        }

        @EventHandler(priority = EventPriority.MONITOR)
        fun onQuit(event: PlayerQuitEvent) {
            retainedEffects.remove(event.player)
            retainedExperience.remove(event.player)
        }

        private data class Experience(
            val level: Int,
            val progress: Float,
            val total: Int,
        ) {
            fun restore(player: Player) {
                player.level = level
                player.exp = progress
                player.totalExperience = total
            }
        }
    }

private val protectedProfileDeath = requireNotNull(NamespacedKey.fromString("sharecontrol:profiles_protected_death"))

internal fun Player.hasProtectedProfileDeath(): Boolean =
    persistentDataContainer.has(protectedProfileDeath, PersistentDataType.BYTE)

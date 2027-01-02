// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.profiles

import com.destroystokyo.paper.event.player.PlayerPostRespawnEvent
import com.google.inject.Inject
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.entity.EntityPotionEffectEvent
import org.bukkit.event.entity.EntityResurrectEvent
import org.bukkit.event.entity.PlayerDeathEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.event.player.PlayerRespawnEvent
import org.bukkit.potion.PotionEffect
import ru.h1karo.sharecontrol.paper.event.profiles.access.ProfileActionGuard
import ru.h1karo.sharecontrol.paper.event.profiles.admission.ProfileAdmission
import ru.h1karo.sharecontrol.paper.event.profiles.temporary.ProfileTemporaryItems
import ru.h1karo.sharecontrol.paper.event.profiles.transition.ProfileCoordinator
import ru.h1karo.sharecontrol.paper.storage.profiles.InvalidProtectedExperienceException
import ru.h1karo.sharecontrol.paper.storage.profiles.clearProtectedProfileDeath
import ru.h1karo.sharecontrol.paper.storage.profiles.hasProtectedProfileDeath
import ru.h1karo.sharecontrol.paper.storage.profiles.restoreProtectedProfileExperience
import ru.h1karo.sharecontrol.paper.storage.profiles.retainProtectedProfileExperience
import java.util.IdentityHashMap

internal class ProfileDeathListener
    @Inject
    constructor(
        private val profiles: ProfileCoordinator,
        private val admission: ProfileAdmission,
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
            if (actions.blocks(event.entity)) {
                preserveProfile(event)
            }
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

                try {
                    temporaryItems.retain(player, state.playableMode)
                } catch (_: ProfileTemporaryItems.SettlementFailure) {
                    if (!alreadyProtected) {
                        player.clearProtectedProfileDeath()
                    }

                    event.isCancelled = true
                    return
                }

                retainedEffects[player] = player.activePotionEffects.toList()
            } else {
                if (!event.isCancelled) {
                    player.clearProtectedProfileDeath()
                }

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
            // Death can interrupt an earlier world listener before it reports this visit.
            val visits = profiles.findMembership(player)?.visits
            visits?.observeLiveWorld(player.world.uid)
            if (event.respawnReason == PlayerRespawnEvent.RespawnReason.END_PORTAL) {
                visits?.beginEndPortal()
                return
            }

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
                val visits = profiles.findMembership(player)?.visits
                visits?.observeLiveWorld(player.world.uid)
                admission.resume(player, visits?.finishEndPortal())
                return
            }

            val protectedDeath = player.hasProtectedProfileDeath()
            try {
                player.restoreProtectedProfileExperience()
                // Reapply an effect only when respawn removed its live instance.
                for (effect in effects) {
                    if (!player.hasPotionEffect(effect.type)) {
                        player.addPotionEffect(effect)
                    }
                }

                player.clearProtectedProfileDeath()
            } catch (_: InvalidProtectedExperienceException) {
                // Leave the marker in place for completeRespawn to quarantine the session.
            }

            val attempt = profiles.completeRespawn(player)
            admission.resume(player, if (protectedDeath) attempt?.fallbackVisit else null)
        }

        @EventHandler(priority = EventPriority.MONITOR)
        fun onQuit(event: PlayerQuitEvent) {
            retainedEffects.remove(event.player)
        }
    }

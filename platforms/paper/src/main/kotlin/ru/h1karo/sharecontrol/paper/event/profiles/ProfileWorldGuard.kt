// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.profiles

import com.destroystokyo.paper.event.player.PlayerLaunchProjectileEvent
import com.google.inject.Inject
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.block.BlockBreakEvent
import org.bukkit.event.block.BlockPlaceEvent
import org.bukkit.event.entity.EntityDamageByEntityEvent
import org.bukkit.event.player.PlayerArmorStandManipulateEvent
import org.bukkit.event.player.PlayerBucketEmptyEvent
import org.bukkit.event.player.PlayerBucketFillEvent
import org.bukkit.event.player.PlayerFishEvent
import org.bukkit.event.player.PlayerInteractAtEntityEvent
import org.bukkit.event.player.PlayerInteractEntityEvent
import org.bukkit.event.player.PlayerInteractEvent

internal class ProfileWorldGuard
    @Inject
    constructor(
        private val actions: ProfileActionGuard,
    ) : Listener {
        @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
        fun onPlace(event: BlockPlaceEvent) {
            actions.veto(event.player, event)
        }

        @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
        fun onBreak(event: BlockBreakEvent) {
            actions.veto(event.player, event)
        }

        @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
        fun onInteract(event: PlayerInteractEvent) {
            actions.veto(event.player, event)
        }

        @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
        fun onInteractEntity(event: PlayerInteractEntityEvent) {
            actions.veto(event.player, event)
        }

        @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
        fun onInteractAtEntity(event: PlayerInteractAtEntityEvent) {
            actions.veto(event.player, event)
        }

        @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
        fun onArmorStand(event: PlayerArmorStandManipulateEvent) {
            actions.veto(event.player, event)
        }

        @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
        fun onAttack(event: EntityDamageByEntityEvent) {
            actions.veto(event.damager as? Player, event)
        }

        @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
        fun onBucketFill(event: PlayerBucketFillEvent) {
            actions.veto(event.player, event)
        }

        @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
        fun onBucketEmpty(event: PlayerBucketEmptyEvent) {
            actions.veto(event.player, event)
        }

        @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
        fun onFish(event: PlayerFishEvent) {
            actions.veto(event.player, event)
        }

        @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
        fun onProjectile(event: PlayerLaunchProjectileEvent) {
            actions.veto(event.player, event)
        }
    }

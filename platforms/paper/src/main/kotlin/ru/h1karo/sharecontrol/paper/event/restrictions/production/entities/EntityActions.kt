// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.restrictions.production.entities

import com.google.inject.Inject
import io.papermc.paper.event.player.PlayerItemFrameChangeEvent
import io.papermc.paper.event.player.PrePlayerAttackEntityEvent
import org.bukkit.entity.Entity
import org.bukkit.entity.Player
import org.bukkit.entity.Projectile
import org.bukkit.entity.Vehicle
import org.bukkit.event.Cancellable
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.entity.EntityDamageByEntityEvent
import org.bukkit.event.entity.EntityEnterLoveModeEvent
import org.bukkit.event.entity.EntityMountEvent
import org.bukkit.event.hanging.HangingBreakByEntityEvent
import org.bukkit.event.player.PlayerArmorStandManipulateEvent
import org.bukkit.event.player.PlayerInteractEntityEvent
import org.bukkit.event.player.PlayerShearEntityEvent
import org.bukkit.event.vehicle.VehicleDamageEvent
import ru.h1karo.sharecontrol.core.restrictions.interaction.ProductionAction
import ru.h1karo.sharecontrol.paper.event.restrictions.production.ProductionGuard

internal class EntityActions
    @Inject
    constructor(
        private val guard: ProductionGuard,
    ) : Listener {
        // PlayerInteractAtEntityEvent shares this handler list on Paper 26.3.
        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        fun interact(event: PlayerInteractEntityEvent) {
            val target = event.rightClicked
            val player = event.player
            val item = player.inventory.getItem(event.hand)
            val action = target.contactAction(player, item) ?: return
            guard.reserveOrCancel(player, action, event)
        }

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        fun stand(event: PlayerArmorStandManipulateEvent) {
            guard.reserveOrCancel(event.player, ProductionAction.EQUIPMENT, event)
        }

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        fun frame(event: PlayerItemFrameChangeEvent) {
            guard.reserveOrCancel(event.player, ProductionAction.FRAME, event)
        }

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        fun shear(event: PlayerShearEntityEvent) = guard.reserveOrCancel(event.player, ProductionAction.SHEAR, event)

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        fun feed(event: EntityEnterLoveModeEvent) {
            val player = event.humanEntity as? Player ?: return
            guard.reserveOrCancel(player, ProductionAction.FEED, event)
        }

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        fun attack(event: PrePlayerAttackEntityEvent) {
            guard.reserveOrCancel(event.player, ProductionAction.DAMAGE, event)
        }

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        fun damage(event: EntityDamageByEntityEvent) = reserveDamageOrCancel(event.damager, event)

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        fun vehicle(event: VehicleDamageEvent) = reserveDamageOrCancel(event.attacker, event)

        // Boat submersion and the rider capacity check can disagree at the water's edge.
        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        fun board(event: EntityMountEvent) {
            val player = event.entity as? Player ?: return
            if (event.mount is Vehicle) {
                guard.reserveOrCancel(player, ProductionAction.INTERACT, event)
            }
        }

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        fun hanging(event: HangingBreakByEntityEvent) = reserveDamageOrCancel(event.remover, event)

        private fun reserveDamageOrCancel(
            source: Entity?,
            event: Cancellable,
        ) {
            val actor =
                when (source) {
                    is Player -> source
                    is Projectile -> source.shooter
                    else -> return
                }

            if (actor == null || actor is Player) {
                guard.reserveOrCancel(actor, ProductionAction.DAMAGE, event)
            }
        }
    }

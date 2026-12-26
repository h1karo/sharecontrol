// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.entities

import com.google.inject.Inject
import io.papermc.paper.entity.Leashable
import io.papermc.paper.event.player.PlayerItemFrameChangeEvent
import io.papermc.paper.event.player.PrePlayerAttackEntityEvent
import org.bukkit.Material
import org.bukkit.entity.AbstractHorse
import org.bukkit.entity.AbstractVillager
import org.bukkit.entity.Animals
import org.bukkit.entity.ArmorStand
import org.bukkit.entity.Boat
import org.bukkit.entity.Entity
import org.bukkit.entity.ItemFrame
import org.bukkit.entity.Mannequin
import org.bukkit.entity.Minecart
import org.bukkit.entity.Player
import org.bukkit.entity.Projectile
import org.bukkit.event.Cancellable
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.entity.EntityDamageByEntityEvent
import org.bukkit.event.entity.EntityEnterLoveModeEvent
import org.bukkit.event.hanging.HangingBreakByEntityEvent
import org.bukkit.event.player.PlayerArmorStandManipulateEvent
import org.bukkit.event.player.PlayerInteractEntityEvent
import org.bukkit.event.player.PlayerShearEntityEvent
import org.bukkit.event.vehicle.VehicleDamageEvent
import org.bukkit.inventory.InventoryHolder
import ru.h1karo.sharecontrol.core.restrictions.interaction.ProductionAction
import ru.h1karo.sharecontrol.paper.event.restrictions.ProductionGuard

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
            if (opensView(target, player, item.type)) {
                return
            }

            val action =
                when {
                    target is ItemFrame -> ProductionAction.FRAME
                    target is ArmorStand || target is Mannequin -> ProductionAction.EQUIPMENT
                    item.type == Material.SHEARS -> ProductionAction.SHEAR
                    item.type.name.endsWith("BUCKET") -> ProductionAction.BUCKET
                    item.type.name.endsWith("_SPAWN_EGG") -> ProductionAction.SPAWN
                    target is Animals && target.isBreedItem(item.type) -> ProductionAction.FEED
                    else -> ProductionAction.INTERACT
                }

            guard.check(player, action, event)
        }

        private fun opensView(
            target: Entity,
            player: Player,
            item: Material,
        ): Boolean {
            // Entity.interact runs before chest boat boarding and before the animal menu.
            val direct = item.name.endsWith("_SPAWN_EGG") || target.hasDirectAction(player, item)
            return when {
                target is Minecart -> target is InventoryHolder
                direct -> false
                target is AbstractVillager -> target.isAdult
                target is Player -> true
                target is Boat -> target.opensStorage(player)
                target is AbstractHorse -> target.opensStorage(player)
                else -> false
            }
        }

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        fun stand(event: PlayerArmorStandManipulateEvent) = guard.check(event.player, ProductionAction.EQUIPMENT, event)

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        fun frame(event: PlayerItemFrameChangeEvent) = guard.check(event.player, ProductionAction.FRAME, event)

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        fun shear(event: PlayerShearEntityEvent) = guard.check(event.player, ProductionAction.SHEAR, event)

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        fun feed(event: EntityEnterLoveModeEvent) {
            val player = event.humanEntity as? Player ?: return
            guard.check(player, ProductionAction.FEED, event)
        }

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        fun attack(event: PrePlayerAttackEntityEvent) = guard.check(event.player, ProductionAction.DAMAGE, event)

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        fun damage(event: EntityDamageByEntityEvent) = checkDamage(event.damager, event)

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        fun vehicle(event: VehicleDamageEvent) = checkDamage(event.attacker, event)

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        fun hanging(event: HangingBreakByEntityEvent) = checkDamage(event.remover, event)

        private fun checkDamage(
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
                guard.check(actor, ProductionAction.DAMAGE, event)
            }
        }
    }

private fun AbstractHorse.opensStorage(player: Player): Boolean =
    isAdult && isTamed && passengers.isEmpty() && player.isSneaking

private fun Boat.opensStorage(player: Player): Boolean =
    this is InventoryHolder && (player.isSneaking || passengers.isNotEmpty() || isUnderWater)

private fun Entity.hasDirectAction(
    player: Player,
    item: Material,
): Boolean {
    if (this !is Leashable) {
        return false
    }

    return item == Material.LEAD || item == Material.SHEARS || (isLeashed && leashHolder == player)
}

// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.restrictions.production.items

import com.destroystokyo.paper.event.player.PlayerLaunchProjectileEvent
import com.google.inject.Inject
import io.papermc.paper.event.block.PlayerShearBlockEvent
import org.bukkit.Material
import org.bukkit.entity.LeashHitch
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.block.Action
import org.bukkit.event.block.BlockFertilizeEvent
import org.bukkit.event.entity.EntityPlaceEvent
import org.bukkit.event.entity.EntityShootBowEvent
import org.bukkit.event.hanging.HangingPlaceEvent
import org.bukkit.event.player.PlayerBucketEmptyEvent
import org.bukkit.event.player.PlayerBucketEntityEvent
import org.bukkit.event.player.PlayerBucketEvent
import org.bukkit.event.player.PlayerBucketFillEvent
import org.bukkit.event.player.PlayerFishEvent
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.event.player.PlayerItemConsumeEvent
import ru.h1karo.sharecontrol.core.restrictions.interaction.MachineProduction.ALLOW
import ru.h1karo.sharecontrol.core.restrictions.interaction.ProductionAction
import ru.h1karo.sharecontrol.core.restrictions.interaction.reviewedPlacement
import ru.h1karo.sharecontrol.paper.config.PluginSettings
import ru.h1karo.sharecontrol.paper.event.restrictions.production.ProductionGuard
import ru.h1karo.sharecontrol.paper.event.restrictions.production.ProductionGuard.Refused
import ru.h1karo.sharecontrol.paper.event.restrictions.production.ProductionOrigins

@Suppress("TooManyFunctions")
internal class ItemActions
    @Inject
    constructor(
        private val guard: ProductionGuard,
        private val settings: PluginSettings,
        private val origins: ProductionOrigins,
    ) : Listener {
        private val itemUse = ItemUse(guard, origins)

        @EventHandler(priority = EventPriority.MONITOR)
        fun use(event: PlayerInteractEvent) {
            if (event.action == Action.RIGHT_CLICK_AIR || event.action == Action.RIGHT_CLICK_BLOCK) {
                applyItemPolicy(event)
            }
        }

        private fun applyItemPolicy(event: PlayerInteractEvent) {
            val held = event.heldMaterials()
            val rules = settings.current.worlds.resolve(event.player.world.name)
            val items = held.filterNot { it.isAir || rules.reviewedPlacement(it.key.key) }
            itemUse.applyTo(event, items)
        }

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        fun fill(event: PlayerBucketFillEvent) {
            val milk = event.itemStack?.type == Material.MILK_BUCKET
            reserveBucketOrCancel(event, milk)
        }

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        fun empty(event: PlayerBucketEmptyEvent) = reserveBucketOrCancel(event, milk = false)

        private fun reserveBucketOrCancel(
            event: PlayerBucketEvent,
            milk: Boolean,
        ) {
            val player = event.player
            try {
                guard.authorizeAndReserve(player, ProductionAction.BUCKET)
            } catch (failure: Refused) {
                guard.sendRefusalNotice(player, failure)
                event.isCancelled = true
                return
            }

            if (!milk && origins.readAndReportFailure(event.block) != ALLOW) {
                event.isCancelled = true
            }
        }

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        fun capture(event: PlayerBucketEntityEvent) {
            guard.reserveOrCancel(event.player, ProductionAction.BUCKET, event)
        }

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        fun fertilize(event: BlockFertilizeEvent) {
            // Dispenser use has no player and goes through BlockPreDispenseEvent.
            event.player?.let { guard.reserveOrCancel(it, ProductionAction.FERTILIZE, event) }
        }

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        fun place(event: EntityPlaceEvent) = guard.reserveOrCancel(event.player, ProductionAction.SPAWN, event)

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        fun hang(event: HangingPlaceEvent) {
            val action = if (event.entity is LeashHitch) ProductionAction.INTERACT else ProductionAction.SPAWN
            guard.reserveOrCancel(event.player, action, event)
        }

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        fun shear(event: PlayerShearBlockEvent) = guard.reserveOrCancel(event.player, ProductionAction.SHEAR, event)

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        fun fish(event: PlayerFishEvent) = guard.reserveOrCancel(event.player, ProductionAction.FISH, event)

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        fun consume(event: PlayerItemConsumeEvent) {
            guard.reserveOrCancel(event.player, itemAction(event.item.type), event)
        }

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        fun shoot(event: EntityShootBowEvent) {
            val player = event.entity as? Player ?: return
            guard.reserveOrCancel(player, ProductionAction.PROJECTILE, event)
        }

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        fun launch(event: PlayerLaunchProjectileEvent) {
            guard.reserveOrCancel(event.player, ProductionAction.PROJECTILE, event)
        }
    }

internal fun PlayerInteractEvent.heldMaterials(): Set<Material> {
    val live = hand?.let { player.inventory.getItem(it).type } ?: material
    return setOf(material, live)
}

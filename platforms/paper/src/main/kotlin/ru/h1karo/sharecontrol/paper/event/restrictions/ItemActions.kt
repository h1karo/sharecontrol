// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.restrictions

import com.destroystokyo.paper.event.player.PlayerLaunchProjectileEvent
import com.google.inject.Inject
import io.papermc.paper.event.block.PlayerShearBlockEvent
import org.bukkit.Material
import org.bukkit.Tag
import org.bukkit.block.Block
import org.bukkit.block.data.Ageable
import org.bukkit.block.data.Levelled
import org.bukkit.block.data.type.CaveVinesPlant
import org.bukkit.block.data.type.ChiseledBookshelf
import org.bukkit.block.data.type.Jukebox
import org.bukkit.block.data.type.Lectern
import org.bukkit.block.data.type.RespawnAnchor
import org.bukkit.entity.Player
import org.bukkit.event.Event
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
import org.bukkit.event.player.PlayerBucketFillEvent
import org.bukkit.event.player.PlayerFishEvent
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.event.player.PlayerItemConsumeEvent
import ru.h1karo.sharecontrol.core.restrictions.interaction.ProductionAction
import ru.h1karo.sharecontrol.core.restrictions.interaction.reviewedPlacement
import ru.h1karo.sharecontrol.paper.config.PluginSettings

@Suppress("TooManyFunctions")
internal class ItemActions
    @Inject
    constructor(
        private val guard: ProductionGuard,
        private val settings: PluginSettings,
        private val origins: ProductionOrigins,
    ) : Listener {
        @EventHandler(priority = EventPriority.MONITOR)
        fun use(event: PlayerInteractEvent) {
            if (event.action == Action.RIGHT_CLICK_AIR || event.action == Action.RIGHT_CLICK_BLOCK) {
                checkUse(event)
            }
        }

        private fun checkUse(event: PlayerInteractEvent) {
            val held = event.heldMaterials()
            val rules = settings.current.resolve(event.player.world.name)
            val items = held.filterNot { it.isAir || rules.reviewedPlacement(it.key.key) }
            val input = event.clickedBlock?.takeIf { !event.bypassesBlock() && it.takesInput(items) }
            val direct = input != null
            val denied = Event.Result.DENY
            if (event.useItemInHand() == denied && (!direct || event.useInteractedBlock() == denied)) {
                return
            }

            val player = event.player
            val actions = actions(items, direct)
            val blockAllowed = event.useInteractedBlock() != denied && event.clickedBlock != null
            val mayOpen = !direct && blockAllowed && !player.isSneaking
            val authorized = actions.all { guard.allowed(player, it, silent = mayOpen) }
            if (!authorized || (input != null && !origins.ordinary(input))) {
                // A GUI may still open. Pots, campfires and similar blocks handle the item in block use itself.
                event.setUseItemInHand(denied)
                if (direct) {
                    event.setUseInteractedBlock(denied)
                }
            }
        }

        private fun actions(
            items: List<Material>,
            direct: Boolean,
        ): Set<ProductionAction> =
            if (items.isEmpty() && direct) {
                setOf(ProductionAction.ITEM)
            } else {
                items.map(::itemAction).toSet()
            }

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        fun fill(event: PlayerBucketFillEvent) {
            if (!guard.allowed(event.player, ProductionAction.BUCKET) || !origins.ordinary(event.block)) {
                event.isCancelled = true
            }
        }

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        fun empty(event: PlayerBucketEmptyEvent) {
            if (!guard.allowed(event.player, ProductionAction.BUCKET) || !origins.ordinary(event.block)) {
                event.isCancelled = true
            }
        }

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        fun capture(event: PlayerBucketEntityEvent) = guard.check(event.player, ProductionAction.BUCKET, event)

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        fun fertilize(event: BlockFertilizeEvent) {
            // Dispenser use has no player and goes through BlockPreDispenseEvent.
            event.player?.let { guard.check(it, ProductionAction.FERTILIZE, event) }
        }

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        fun place(event: EntityPlaceEvent) = guard.check(event.player, ProductionAction.SPAWN, event)

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        fun hang(event: HangingPlaceEvent) = guard.check(event.player, ProductionAction.SPAWN, event)

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        fun shear(event: PlayerShearBlockEvent) = guard.check(event.player, ProductionAction.SHEAR, event)

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        fun fish(event: PlayerFishEvent) = guard.check(event.player, ProductionAction.FISH, event)

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        fun consume(event: PlayerItemConsumeEvent) = guard.check(event.player, itemAction(event.item.type), event)

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        fun shoot(event: EntityShootBowEvent) {
            val player = event.entity as? Player ?: return
            guard.check(player, ProductionAction.PROJECTILE, event)
        }

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        fun launch(event: PlayerLaunchProjectileEvent) = guard.check(event.player, ProductionAction.PROJECTILE, event)
    }

internal fun itemAction(material: Material): ProductionAction =
    when {
        material.name.endsWith("BUCKET") -> ProductionAction.BUCKET
        material == Material.BONE_MEAL -> ProductionAction.FERTILIZE
        material == Material.FISHING_ROD -> ProductionAction.FISH
        material == Material.SHEARS -> ProductionAction.SHEAR
        material.name.endsWith("_SPAWN_EGG") || material in spawnItems -> ProductionAction.SPAWN
        material.name.endsWith("BOAT") || material.name.endsWith("RAFT") -> ProductionAction.SPAWN
        material.name.endsWith("MINECART") -> ProductionAction.SPAWN
        material in projectiles -> ProductionAction.PROJECTILE
        else -> ProductionAction.ITEM
    }

private val spawnItems =
    setOf(Material.ARMOR_STAND, Material.ITEM_FRAME, Material.GLOW_ITEM_FRAME, Material.PAINTING, Material.END_CRYSTAL)

private val projectiles =
    setOf(
        Material.BOW,
        Material.CROSSBOW,
        Material.TRIDENT,
        Material.EGG,
        Material.BLUE_EGG,
        Material.BROWN_EGG,
        Material.SNOWBALL,
        Material.ENDER_PEARL,
        Material.EXPERIENCE_BOTTLE,
        Material.SPLASH_POTION,
        Material.LINGERING_POTION,
        Material.FIREWORK_ROCKET,
        Material.WIND_CHARGE,
    )

private fun PlayerInteractEvent.heldMaterials(): Set<Material> {
    val live = hand?.let { player.inventory.getItem(it).type } ?: material
    return setOf(material, live)
}

private fun PlayerInteractEvent.bypassesBlock(): Boolean {
    val inventory = player.inventory
    val hasItem = !inventory.itemInMainHand.isEmpty || !inventory.itemInOffHand.isEmpty
    return player.isSneaking && hasItem
}

private fun Block.takesInput(items: List<Material>): Boolean =
    when {
        type == Material.LECTERN -> !(blockData as Lectern).hasBook() && items.any(Tag.ITEMS_LECTERN_BOOKS::isTagged)
        items.isEmpty() -> activatesWithoutSpecialItem()
        else -> type in directInputs || hasDirectInputVariant()
    }

// A reviewed block can go into a pot or shelf. Other targets can release an item even with an empty hand.
private fun Block.activatesWithoutSpecialItem(): Boolean =
    when (type) {
        Material.DECORATED_POT, Material.CAKE -> true
        Material.CHISELED_BOOKSHELF -> (blockData as ChiseledBookshelf).occupiedSlots.isNotEmpty()
        Material.JUKEBOX -> (blockData as Jukebox).hasRecord()
        Material.RESPAWN_ANCHOR -> (blockData as RespawnAnchor).charges > 0 && !world.isRespawnAnchorWorks
        Material.COMPOSTER -> (blockData as Levelled).let { it.level == it.maximumLevel }
        Material.SWEET_BERRY_BUSH -> (blockData as Ageable).age >= RIPE_AGE
        Material.CAVE_VINES, Material.CAVE_VINES_PLANT -> (blockData as CaveVinesPlant).hasBerries()
        else -> hasDirectInputVariant()
    }

private const val RIPE_AGE = 2

private fun Block.hasDirectInputVariant(): Boolean =
    when {
        Tag.BEDS.isTagged(type) -> !world.isBedWorks
        type.name.startsWith("POTTED_") -> true
        type.name.endsWith("_SHELF") -> true
        type.name.endsWith("CANDLE_CAKE") -> true
        type.name.endsWith("COPPER_GOLEM_STATUE") -> true
        else -> false
    }

private val directInputs =
    setOf(
        Material.DECORATED_POT,
        Material.CHISELED_BOOKSHELF,
        Material.JUKEBOX,
        Material.TNT,
        Material.PUMPKIN,
        Material.SUSPICIOUS_GRAVEL,
        Material.SUSPICIOUS_SAND,
        Material.CAKE,
        Material.FLOWER_POT,
        Material.CAMPFIRE,
        Material.SOUL_CAMPFIRE,
        Material.COMPOSTER,
        Material.CAULDRON,
        Material.WATER_CAULDRON,
        Material.LAVA_CAULDRON,
        Material.POWDER_SNOW_CAULDRON,
        Material.BEEHIVE,
        Material.BEE_NEST,
        Material.VAULT,
        Material.SPAWNER,
        Material.TRIAL_SPAWNER,
        Material.RESPAWN_ANCHOR,
        Material.END_PORTAL_FRAME,
        Material.SWEET_BERRY_BUSH,
        Material.CAVE_VINES,
        Material.CAVE_VINES_PLANT,
    )

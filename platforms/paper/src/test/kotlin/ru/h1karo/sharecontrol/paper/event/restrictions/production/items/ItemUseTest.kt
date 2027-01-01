// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.restrictions.production.items

import org.bukkit.GameMode
import org.bukkit.Material
import org.bukkit.World
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.block.ChiseledBookshelf
import org.bukkit.block.data.Directional
import org.bukkit.entity.Player
import org.bukkit.event.Event
import org.bukkit.event.block.Action
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.PlayerInventory
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarks
import ru.h1karo.sharecontrol.core.profiles.ProfileAccess
import ru.h1karo.sharecontrol.core.profiles.ProfileMode
import ru.h1karo.sharecontrol.core.profiles.ProfileState
import ru.h1karo.sharecontrol.core.restrictions.interaction.ProductionAction
import ru.h1karo.sharecontrol.paper.access.PaperAccess
import ru.h1karo.sharecontrol.paper.access.PermissionProvider
import ru.h1karo.sharecontrol.paper.config.PluginSettings
import ru.h1karo.sharecontrol.paper.config.PluginSettingsSnapshot
import ru.h1karo.sharecontrol.paper.event.profiles.access.ProfileInventoryUses
import ru.h1karo.sharecontrol.paper.event.restrictions.production.ProductionGuard
import ru.h1karo.sharecontrol.paper.event.restrictions.production.ProductionOrigins
import ru.h1karo.sharecontrol.paper.testing.proxy
import java.util.UUID

internal class ItemUseTest {
    private val id = UUID.randomUUID()
    private var worldId = UUID.randomUUID()
    private val world =
        proxy(World::class.java) {
            when (it) {
                "getUID" -> worldId
                "getName" -> "origin"
                else -> error(it)
            }
        }
    private var live = Material.WATER_BUCKET
    private val inventory =
        proxy(PlayerInventory::class.java) {
            check(it == "getItem" || it == "getItemInMainHand")
            Stack(live)
        }
    private val player = player()
    private val settings =
        object : PluginSettings {
            override val current = PluginSettingsSnapshot.recovery()
        }
    private val uses = ProfileInventoryUses()
    private val requests = mutableListOf<String>()
    private val notices = mutableListOf<String>()
    private val failures = mutableListOf<RuntimeException>()
    private var mode = GameMode.SURVIVAL
    private var active = ProfileMode.SURVIVAL
    private var pending = false
    private var permission: (String) -> Boolean = { true }
    private val guard = guard()
    private val origins = ProductionOrigins(settings, proxy(BlockMarks::class.java)) { error("Unexpected lookup") }
    private val itemUse = ItemUse(guard, origins)

    @Test
    fun offhandChecksEventThenLiveItemAndKeepsTheFirstReservation() {
        permission = { node -> node != "sharecontrol.production.bucket" }
        val event = use()

        assertEquals(listOf("sharecontrol.production.projectile", "sharecontrol.production.bucket"), requests)
        assertEquals(Event.Result.DENY, event.useItemInHand())
        assertEquals(listOf("denied"), notices)
        assertTrue(player in uses)
        assertFalse(player() in uses)
        assertTrue(failures.isEmpty())
    }

    @Test
    fun firstRefusalSkipsLaterPermissionsAndTheNextUseRechecks() {
        permission = { false }
        assertEquals(Event.Result.DENY, use().useItemInHand())
        assertEquals(listOf("sharecontrol.production.projectile"), requests)
        assertFalse(player in uses)

        permission = { true }
        assertEquals(Event.Result.DEFAULT, use().useItemInHand())
        assertTrue(player in uses)
        assertEquals(listOf("denied"), notices)
    }

    @Test
    fun blockedAndChangedProfilesFailSilently() {
        pending = true
        assertEquals(Event.Result.DENY, use().useItemInHand())
        assertTrue(requests.isEmpty())

        pending = false
        permission = {
            worldId = UUID.randomUUID()
            true
        }
        assertEquals(Event.Result.DENY, use().useItemInHand())
        assertEquals(listOf("sharecontrol.production.projectile"), requests)
        assertTrue(notices.isEmpty())
        assertFalse(player in uses)
    }

    @Test
    fun providerFailureIsReportedOnceAndDeniesEveryUseWithItsCause() {
        val cause = IllegalStateException("provider")
        permission = { throw cause }
        val refusal =
            assertThrows<ProductionGuard.Refused> {
                guard.authorizeAndReserve(player, ProductionAction.PROJECTILE)
            }
        assertSame(cause, refusal.cause)
        assertEquals(Event.Result.DENY, use().useItemInHand())
        assertEquals(listOf(cause), failures)
        assertEquals(listOf("denied"), notices)
        assertFalse(player in uses)
    }

    @Test
    fun failedProviderThatChangesWorldStillHasACauseAndNoPlayerNotice() {
        val cause = IllegalStateException("world changed")
        permission = {
            worldId = UUID.randomUUID()
            throw cause
        }
        val refusal =
            assertThrows<ProductionGuard.Refused> {
                guard.authorizeAndReserve(player, ProductionAction.PROJECTILE)
            }
        assertSame(cause, refusal.cause)
        assertEquals(Event.Result.DENY, use().useItemInHand())
        assertTrue(notices.isEmpty())
        assertFalse(player in uses)
    }

    @Test
    fun reentrantDenialDoesNotReplaceOuterReservationOrRecipient() {
        val replacement = player()
        permission = {
            permission = { false }
            val nested = use(replacement)
            assertEquals(Event.Result.DENY, nested.useItemInHand())
            true
        }
        live = Material.EGG
        assertEquals(Event.Result.DEFAULT, use().useItemInHand())
        assertTrue(player in uses)
        assertFalse(replacement in uses)
        assertEquals(listOf("other denied"), notices)
    }

    @Test
    fun offhandFallbackLeavesTheMenuAvailableWithoutSendingANotice() {
        permission = { false }
        val shelf = shelf(side = true)
        val item = Stack(live)
        val event =
            PlayerInteractEvent(player, Action.RIGHT_CLICK_BLOCK, item, shelf, BlockFace.NORTH, EquipmentSlot.OFF_HAND)
        itemUse.applyTo(event, event.heldMaterials().toList())
        assertEquals(Event.Result.ALLOW, event.useInteractedBlock())
        assertEquals(Event.Result.DENY, event.useItemInHand())
        assertEquals(listOf("sharecontrol.production.bucket"), requests)
        assertTrue(notices.isEmpty())
        assertFalse(player in uses)
    }

    @Test
    fun blockRefusalDeniesBothChannelsBeforeFallbackOrMarkLookup() {
        permission = { false }
        val shelf = shelf(side = false)
        val item = Stack(live)
        val event =
            PlayerInteractEvent(player, Action.RIGHT_CLICK_BLOCK, item, shelf, BlockFace.NORTH, EquipmentSlot.HAND)
        itemUse.applyTo(event, event.heldMaterials().toList())
        assertEquals(Event.Result.DENY, event.useInteractedBlock())
        assertEquals(Event.Result.DENY, event.useItemInHand())
        assertEquals(listOf("sharecontrol.production.item"), requests)
        assertEquals(listOf("denied"), notices)
        assertFalse(player in uses)
    }

    @Test
    fun lostProfileAfterGrantStopsBeforeTheSecondHeldItem() {
        permission = {
            pending = true
            true
        }
        assertEquals(Event.Result.DENY, use().useItemInHand())
        assertEquals(listOf("sharecontrol.production.projectile"), requests)
        assertTrue(notices.isEmpty())
        assertFalse(player in uses)
    }

    @Test
    fun matchingAdventureProfileCannotAuthorizeAnActionStartedInSurvival() {
        permission = {
            mode = GameMode.ADVENTURE
            active = ProfileMode.ADVENTURE
            true
        }
        live = Material.EGG
        assertEquals(Event.Result.DENY, use().useItemInHand())
        assertEquals(listOf("sharecontrol.production.projectile"), requests)
        assertTrue(notices.isEmpty())
        assertFalse(player in uses)

        assertEquals(Event.Result.DEFAULT, use().useItemInHand())
        assertTrue(player in uses)
    }

    @Test
    fun pendingShelfChangeDeniesBothChannelsAfterReservationBeforeBucketFallback() {
        val shelf = shelf(side = false)
        val item = Stack(live)
        val event =
            PlayerInteractEvent(player, Action.RIGHT_CLICK_BLOCK, item, shelf, BlockFace.NORTH, EquipmentSlot.HAND)
        val blocked = ProductionOrigins(settings, proxy(BlockMarks::class.java)) { true }
        ItemUse(guard, blocked).applyTo(event, event.heldMaterials().toList())

        assertEquals(Event.Result.DENY, event.useInteractedBlock())
        assertEquals(Event.Result.DENY, event.useItemInHand())
        assertEquals(listOf("sharecontrol.production.item"), requests)
        assertTrue(notices.isEmpty())
        assertTrue(player in uses)
    }

    private fun shelf(side: Boolean): Block {
        val data =
            if (side) {
                proxy(org.bukkit.block.data.type.ChiseledBookshelf::class.java) { BlockFace.SOUTH }
            } else {
                proxy(Directional::class.java) { BlockFace.NORTH }
            }
        return proxy(Block::class.java) {
            when (it) {
                "getType" -> if (side) Material.CHISELED_BOOKSHELF else Material.OAK_SHELF
                "getBlockData" -> data
                "getWorld" -> world
                "getX", "getY", "getZ" -> 0
                "getState" -> proxy(ChiseledBookshelf::class.java)
                else -> error(it)
            }
        }
    }

    private fun guard(): ProductionGuard {
        val actions = ProductionAction.entries.map { it.permission }.associateBy { it.node }
        val provider =
            PermissionProvider { _, node ->
                requests += node
                permission(node)
            }
        val access = PaperAccess(provider, actions::get) { _, cause -> failures += cause }
        val profiles =
            ProfileAccess {
                if (pending) ProfileState.Unavailable(active) else ProfileState.admitted(active)
            }
        return ProductionGuard(profiles, uses, access, settings) { recipient, key ->
            notices += if (recipient === player) key else "other $key"
        }
    }

    private fun player(): Player =
        proxy(Player::class.java) {
            when (it) {
                "getGameMode" -> mode
                "getUniqueId" -> id
                "getInventory" -> inventory
                "isSneaking" -> false
                "getWorld" -> world
                else -> error(it)
            }
        }

    private fun use(actor: Player = player): PlayerInteractEvent {
        val held = Stack(Material.EGG)
        val event =
            PlayerInteractEvent(actor, Action.RIGHT_CLICK_AIR, held, null, BlockFace.SELF, EquipmentSlot.OFF_HAND)
        itemUse.applyTo(event, event.heldMaterials().toList())
        return event
    }

    private class Stack(
        private val material: Material,
    ) : ItemStack() {
        override fun getType(): Material = material

        override fun isEmpty(): Boolean = false
    }
}

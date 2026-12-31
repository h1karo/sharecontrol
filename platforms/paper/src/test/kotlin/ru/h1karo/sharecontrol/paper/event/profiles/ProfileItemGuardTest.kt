// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.profiles

import io.papermc.paper.event.player.PlayerPickBlockEvent
import io.papermc.paper.event.player.PlayerPickEntityEvent
import org.bukkit.GameMode
import org.bukkit.World
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.block.Lectern
import org.bukkit.entity.AbstractArrow
import org.bukkit.entity.Entity
import org.bukkit.entity.Item
import org.bukkit.entity.Player
import org.bukkit.event.Event
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.block.Action
import org.bukkit.event.enchantment.EnchantItemEvent
import org.bukkit.event.entity.EntityPickupItemEvent
import org.bukkit.event.inventory.TradeSelectEvent
import org.bukkit.event.player.PlayerDropItemEvent
import org.bukkit.event.player.PlayerEditBookEvent
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.event.player.PlayerItemHeldEvent
import org.bukkit.event.player.PlayerPickupArrowEvent
import org.bukkit.event.player.PlayerTakeLecternBookEvent
import org.bukkit.inventory.InventoryView
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.LecternInventory
import org.bukkit.inventory.meta.BookMeta
import org.bukkit.inventory.view.MerchantView
import org.bukkit.plugin.EventExecutor
import org.bukkit.plugin.Plugin
import org.bukkit.plugin.RegisteredListener
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import ru.h1karo.sharecontrol.core.profiles.ProfileAccess
import ru.h1karo.sharecontrol.core.profiles.ProfileState
import ru.h1karo.sharecontrol.paper.config.PluginConfigurationReader
import ru.h1karo.sharecontrol.paper.config.PluginSettings
import ru.h1karo.sharecontrol.paper.context.playerMode
import java.lang.reflect.Proxy
import java.util.UUID

internal class ProfileItemGuardTest {
    @Test
    fun merchantSelectionUsesTheSameProfileVetoAsOtherInventoryActions() {
        val pending = player(GameMode.SURVIVAL)
        val restrictedCreative = player(GameMode.CREATIVE)
        val ready = player(GameMode.SURVIVAL)

        TestProfileEvents().use { events ->
            events.register(ProfileItemGuard(ProfileActionGuard(profilesWithPending(pending), profileSettings())))
            val cancellations =
                listOf(pending, restrictedCreative, ready).map { player ->
                    val view =
                        proxy(MerchantView::class.java) { method ->
                            check(method == "getPlayer")
                            player
                        }
                    val event = TradeSelectEvent(view, 0)
                    events.dispatch(event)
                    event.isCancelled
                }

            assertEquals(listOf(true, true, false), cancellations)
        }
    }

    @Test
    fun enchantingVetoOnlyChangesCancellation() {
        val pending = player(GameMode.SURVIVAL)
        val restrictedCreative = player(GameMode.CREATIVE)
        val ready = player(GameMode.SURVIVAL)
        val item = object : ItemStack() {}
        val cost = 1

        TestProfileEvents().use { events ->
            events.register(ProfileItemGuard(ProfileActionGuard(profilesWithPending(pending), profileSettings())))
            val cancellations =
                listOf(pending, restrictedCreative, ready).map { player ->
                    val event = enchantmentRequest(player, item, cost)
                    events.dispatch(event)

                    assertSame(item, event.item)
                    assertEquals(cost, event.expLevelCost)
                    assertTrue(event.enchantsToAdd.isEmpty())
                    event.isCancelled
                }

            assertEquals(listOf(true, true, false), cancellations)
        }
    }

    @Suppress("NULL_FOR_NONNULL_TYPE")
    private fun enchantmentRequest(
        player: Player,
        item: ItemStack,
        cost: Int,
    ): EnchantItemEvent {
        val view = proxy(InventoryView::class.java) { error("Unexpected enchantment view call: $it") }
        val table = proxy(Block::class.java) { error("Unexpected enchantment table call: $it") }
        // The guard does not read the hint, which would require Paper's enchantment registry.
        return EnchantItemEvent(player, view, table, item, cost, emptyMap(), null, cost, 0)
    }

    @Test
    fun blocksPendingAndRestrictedCreativePlayersOnTheRegisteredSlotChangePath() {
        val pending = player(GameMode.SURVIVAL)
        val restrictedCreative = player(GameMode.CREATIVE)
        val ready = player(GameMode.SURVIVAL)
        val settings = profileSettings()
        val profiles =
            ProfileAccess { id ->
                val blocked = id == pending.uniqueId
                val mode = if (id == restrictedCreative.uniqueId) GameMode.CREATIVE else GameMode.SURVIVAL
                ProfileState(mode.playerMode(), usableProfile = !blocked, pendingOrQuarantined = blocked)
            }
        val listener = ProfileItemGuard(ProfileActionGuard(profiles, settings))

        assertTrue(slotChangeCancelled(listener, pending))
        assertTrue(slotChangeCancelled(listener, restrictedCreative))
        assertFalse(slotChangeCancelled(listener, ready))
        assertTrue(slotChangeCancelled(listener, ready, previouslyCancelled = true))
    }

    @Test
    fun blocksArrowPickupDuringAPlayableProfileTransition() {
        val pending = player(GameMode.SURVIVAL)
        val ready = player(GameMode.SURVIVAL)
        val settings = profileSettings()
        val profiles =
            ProfileAccess { id ->
                val blocked = id == pending.uniqueId
                ProfileState(GameMode.SURVIVAL.playerMode(), usableProfile = !blocked, pendingOrQuarantined = blocked)
            }
        val item = proxy(Item::class.java) { error("Unexpected pickup item call: $it") }
        val arrow = proxy(AbstractArrow::class.java) { error("Unexpected arrow call: $it") }

        var cancellationReachedTheLaterHandler = false
        val laterHandler =
            object : Listener {
                @EventHandler(priority = EventPriority.HIGHEST)
                fun reopenPickup(event: PlayerPickupArrowEvent) {
                    if (event.player.uniqueId == pending.uniqueId) {
                        cancellationReachedTheLaterHandler = event.isCancelled
                    }

                    event.isCancelled = false
                }
            }

        TestProfileEvents().use { events ->
            events.register(ProfileItemGuard(ProfileActionGuard(profiles, settings)))
            events.register(laterHandler)
            val blockedPickup = PlayerPickupArrowEvent(pending, item, arrow)
            val allowedPickup = PlayerPickupArrowEvent(ready, item, arrow)
            events.dispatch(blockedPickup)
            events.dispatch(allowedPickup)

            assertTrue(cancellationReachedTheLaterHandler)
            assertTrue(
                blockedPickup.isCancelled,
                "the final guard restores cancellation after another HIGHEST listener",
            )
            assertFalse(allowedPickup.isCancelled)
        }
    }

    @Test
    fun restoresDropVetoAfterALaterHighestListenerClearsCancellation() {
        val pending = player(GameMode.SURVIVAL)
        val ready = player(GameMode.SURVIVAL)
        val profiles = profilesWithPending(pending)
        val settings = profileSettings()
        val item = proxy(Item::class.java) { error("Unexpected item call: $it") }
        var cancellationReachedTheLaterHandler = false
        val laterHandler =
            object : Listener {
                @EventHandler(priority = EventPriority.HIGHEST)
                fun reopenDrop(event: PlayerDropItemEvent) {
                    if (event.player.uniqueId == pending.uniqueId) {
                        cancellationReachedTheLaterHandler = event.isCancelled
                        event.isCancelled = false
                    }
                }
            }

        TestProfileEvents().use { events ->
            events.register(ProfileItemGuard(ProfileActionGuard(profiles, settings)))
            events.register(laterHandler)
            val blockedDrop = PlayerDropItemEvent(pending, item)
            val allowedDrop = PlayerDropItemEvent(ready, item)

            events.dispatch(blockedDrop)
            events.dispatch(allowedDrop)

            assertTrue(cancellationReachedTheLaterHandler)
            assertTrue(blockedDrop.isCancelled)
            assertFalse(allowedDrop.isCancelled)
        }
    }

    @Test
    fun restoresPickupVetoAfterALaterHighestListenerClearsCancellation() {
        val pending = player(GameMode.SURVIVAL)
        val ready = player(GameMode.SURVIVAL)
        val profiles = profilesWithPending(pending)
        val settings = profileSettings()
        val item = proxy(Item::class.java) { error("Unexpected item call: $it") }
        var cancellationReachedTheLaterHandler = false
        val laterHandler =
            object : Listener {
                @EventHandler(priority = EventPriority.HIGHEST)
                fun reopenPickup(event: EntityPickupItemEvent) {
                    if (event.entity.uniqueId == pending.uniqueId) {
                        cancellationReachedTheLaterHandler = event.isCancelled
                        event.isCancelled = false
                    }
                }
            }

        TestProfileEvents().use { events ->
            events.register(ProfileItemGuard(ProfileActionGuard(profiles, settings)))
            events.register(laterHandler)
            val blockedPickup = EntityPickupItemEvent(pending, item, 0)
            val allowedPickup = EntityPickupItemEvent(ready, item, 0)

            events.dispatch(blockedPickup)
            events.dispatch(allowedPickup)

            assertTrue(cancellationReachedTheLaterHandler)
            assertTrue(blockedPickup.isCancelled)
            assertFalse(allowedPickup.isCancelled)
        }
    }

    @Test
    fun blocksTakingALecternBookOnlyWhileTheProfileIsPending() {
        val pending = player(GameMode.SURVIVAL)
        val ready = player(GameMode.SURVIVAL)
        val lectern = proxy(Lectern::class.java) { error("Unexpected lectern call: $it") }
        val inventory = proxy(LecternInventory::class.java) { error("Unexpected lectern inventory call: $it") }
        val blocked = PlayerTakeLecternBookEvent(pending, inventory, lectern)
        val allowed = PlayerTakeLecternBookEvent(ready, inventory, lectern)
        val guard = ProfileItemGuard(ProfileActionGuard(profilesWithPending(pending), profileSettings()))

        TestProfileEvents().use { events ->
            events.register(guard)
            events.dispatch(blocked)
            events.dispatch(allowed)
        }

        assertTrue(blocked.isCancelled)
        assertFalse(allowed.isCancelled)
    }

    @Test
    fun blocksPendingPickBlockAndPickEntityButAllowsReadyPlayers() {
        val pending = player(GameMode.SURVIVAL)
        val ready = player(GameMode.SURVIVAL)
        val item = object : ItemStack() {}
        val block = proxy(Block::class.java) { error("Unexpected block call: $it") }
        val entity = proxy(Entity::class.java) { error("Unexpected entity call: $it") }
        val profiles = profilesWithPending(pending)
        val settings = profileSettings()

        TestProfileEvents().use { events ->
            events.register(ProfileItemGuard(ProfileActionGuard(profiles, settings)))
            val blockedBlockPick = PlayerPickBlockEvent(pending, block, item, false, 0, 1)
            val allowedBlockPick = PlayerPickBlockEvent(ready, block, item, false, 0, 1)
            val blockedEntityPick = PlayerPickEntityEvent(pending, entity, item, false, 0, 1)
            val allowedEntityPick = PlayerPickEntityEvent(ready, entity, item, false, 0, 1)

            events.dispatch(blockedBlockPick)
            events.dispatch(allowedBlockPick)
            events.dispatch(blockedEntityPick)
            events.dispatch(allowedEntityPick)

            assertTrue(blockedBlockPick.isCancelled)
            assertFalse(allowedBlockPick.isCancelled)
            assertTrue(blockedEntityPick.isCancelled)
            assertFalse(allowedEntityPick.isCancelled)
        }
    }

    @Test
    fun deniesPendingHeldItemUseAfterBlockUseWasAlreadyDenied() {
        val pending = player(GameMode.SURVIVAL)
        val ready = player(GameMode.SURVIVAL)
        val block = proxy(Block::class.java) { error("Unexpected block call: $it") }
        val profiles = profilesWithPending(pending)
        val settings = profileSettings()

        TestProfileEvents().use { events ->
            events.register(ProfileWorldGuard(ProfileActionGuard(profiles, settings)))
            val blockedInteraction =
                PlayerInteractEvent(pending, Action.RIGHT_CLICK_BLOCK, null, block, BlockFace.UP).apply {
                    setUseInteractedBlock(Event.Result.DENY)
                    setUseItemInHand(Event.Result.DEFAULT)
                }
            val allowedInteraction =
                PlayerInteractEvent(ready, Action.RIGHT_CLICK_BLOCK, null, block, BlockFace.UP).apply {
                    setUseInteractedBlock(Event.Result.DENY)
                    setUseItemInHand(Event.Result.DEFAULT)
                }

            events.dispatch(blockedInteraction)
            events.dispatch(allowedInteraction)

            assertEquals(Event.Result.DENY, blockedInteraction.useItemInHand())
            assertEquals(Event.Result.DEFAULT, allowedInteraction.useItemInHand())
        }
    }

    @Test
    fun blocksBookEditsDuringTransitionsButAllowsReadyPlayersToEdit() {
        val pending = player(GameMode.SURVIVAL)
        val ready = player(GameMode.SURVIVAL)
        val settings = profileSettings()
        val profiles =
            ProfileAccess { id ->
                val blocked = id == pending.uniqueId
                ProfileState(GameMode.SURVIVAL.playerMode(), usableProfile = !blocked, pendingOrQuarantined = blocked)
            }
        val book = proxy(BookMeta::class.java) { error("Unexpected book metadata call: $it") }

        TestProfileEvents().use { events ->
            events.register(ProfileItemGuard(ProfileActionGuard(profiles, settings)))
            val blockedEdit = PlayerEditBookEvent(pending, 0, book, book, false)
            val allowedEdit = PlayerEditBookEvent(ready, 0, book, book, false)

            events.dispatch(blockedEdit)
            events.dispatch(allowedEdit)

            assertTrue(blockedEdit.isCancelled)
            assertFalse(allowedEdit.isCancelled)
        }
    }

    private fun slotChangeCancelled(
        listener: ProfileItemGuard,
        player: Player,
        previouslyCancelled: Boolean = false,
    ): Boolean {
        val event = PlayerItemHeldEvent(player, 0, 1)
        event.isCancelled = previouslyCancelled
        val type = event.javaClass
        val method = listener.javaClass.getMethod("onHeldSlot", type)
        val handler = method.getAnnotation(EventHandler::class.java)
        val plugin = proxy(Plugin::class.java) { error("Unexpected plugin call: $it") }
        val registration =
            RegisteredListener(
                listener,
                EventExecutor.create(method, type),
                handler.priority,
                plugin,
                handler.ignoreCancelled,
            )

        event.handlers.register(registration)
        try {
            event.handlers.registeredListeners.forEach { it.callEvent(event) }
        } finally {
            event.handlers.unregister(registration)
        }

        return event.isCancelled
    }

    private fun profilesWithPending(pending: Player): ProfileAccess =
        ProfileAccess { id ->
            val blocked = id == pending.uniqueId
            ProfileState(GameMode.SURVIVAL.playerMode(), usableProfile = !blocked, pendingOrQuarantined = blocked)
        }

    private fun profileSettings(): PluginSettings =
        object : PluginSettings {
            override val current =
                PluginConfigurationReader().read(
                    """
                    config-version: 1
                    defaults:
                      creative-admission: true
                    worlds:
                      restricted:
                        creative-admission: false
                    """.trimIndent(),
                )
        }

    private fun player(mode: GameMode): Player {
        val id = UUID.randomUUID()
        val world =
            proxy(World::class.java) {
                check(it == "getName") { "Unexpected world call: $it" }
                "restricted"
            }
        return proxy(Player::class.java) {
            when (it) {
                "getUniqueId" -> id
                "getGameMode" -> mode
                "getWorld" -> world
                else -> error("Unexpected player call: $it")
            }
        }
    }

    private fun <T> proxy(
        type: Class<T>,
        read: (String) -> Any?,
    ): T = type.cast(Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { _, method, _ -> read(method.name) })
}

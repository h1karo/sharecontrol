// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.profiles.access

import com.destroystokyo.paper.event.server.ServerTickEndEvent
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
import org.bukkit.event.Cancellable
import org.bukkit.event.Event
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.block.Action
import org.bukkit.event.entity.EntityPickupItemEvent
import org.bukkit.event.inventory.TradeSelectEvent
import org.bukkit.event.player.PlayerDropItemEvent
import org.bukkit.event.player.PlayerEditBookEvent
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.event.player.PlayerItemHeldEvent
import org.bukkit.event.player.PlayerPickupArrowEvent
import org.bukkit.event.player.PlayerTakeLecternBookEvent
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.LecternInventory
import org.bukkit.inventory.meta.BookMeta
import org.bukkit.inventory.view.MerchantView
import org.bukkit.plugin.EventExecutor
import org.bukkit.plugin.Plugin
import org.bukkit.plugin.RegisteredListener
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import ru.h1karo.sharecontrol.core.profiles.ProfileAccess
import ru.h1karo.sharecontrol.core.profiles.ProfileState
import ru.h1karo.sharecontrol.paper.config.PluginConfigurationReader
import ru.h1karo.sharecontrol.paper.config.PluginSettings
import ru.h1karo.sharecontrol.paper.context.playerMode
import ru.h1karo.sharecontrol.paper.event.profiles.TestProfileEvents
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
    fun itemVetoCancelsPendingAndRestrictedCreativeButAllowsReadyProfiles() {
        val pending = player(GameMode.SURVIVAL)
        val restrictedCreative = player(GameMode.CREATIVE)
        val ready = player(GameMode.SURVIVAL)
        val guard = ProfileActionGuard(profilesWithPending(pending), profileSettings())

        val cancellations =
            listOf(pending, restrictedCreative, ready).map { actor ->
                val request = PlayerItemHeldEvent(actor, 0, 1)
                guard.veto(actor, request)
                request.isCancelled
            }
        assertEquals(listOf(true, true, false), cancellations)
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
        val item = proxy(Item::class.java) { error("Unexpected pickup item call: $it") }
        val arrow = proxy(AbstractArrow::class.java) { error("Unexpected arrow call: $it") }
        verifyFinalVeto { PlayerPickupArrowEvent(it, item, arrow) }
    }

    @Test
    fun restoresDropVetoAfterALaterHighestListenerClearsCancellation() {
        val item = proxy(Item::class.java) { error("Unexpected item call: $it") }
        verifyFinalVeto { PlayerDropItemEvent(it, item) }
    }

    @Test
    fun restoresPickupVetoAfterALaterHighestListenerClearsCancellation() {
        val item = proxy(Item::class.java) { error("Unexpected item call: $it") }
        verifyFinalVeto { EntityPickupItemEvent(it, item, 0) }
    }

    private fun <T> verifyFinalVeto(request: (Player) -> T) where T : Event, T : Cancellable {
        val pending = player(GameMode.SURVIVAL)
        val ready = player(GameMode.SURVIVAL)
        val laterHandler = ReopenAction(pending)
        TestProfileEvents().use { events ->
            events.register(ProfileItemGuard(ProfileActionGuard(profilesWithPending(pending), profileSettings())))
            events.register(laterHandler)
            val blocked = request(pending)
            val allowed = request(ready)
            events.dispatch(blocked)
            events.dispatch(allowed)

            assertTrue(laterHandler.sawCancellation)
            assertTrue(blocked.isCancelled)
            assertFalse(allowed.isCancelled)
        }
    }

    private class ReopenAction(
        private val pending: Player,
    ) : Listener {
        var sawCancellation = false
            private set

        @EventHandler(priority = EventPriority.HIGHEST)
        fun reopenArrow(event: PlayerPickupArrowEvent) {
            if (event.player.uniqueId == pending.uniqueId) {
                sawCancellation = event.isCancelled
            }

            event.isCancelled = false
        }

        @EventHandler(priority = EventPriority.HIGHEST)
        fun reopenDrop(event: PlayerDropItemEvent) = reopen(event.player, event)

        @EventHandler(priority = EventPriority.HIGHEST)
        fun reopenPickup(event: EntityPickupItemEvent) = reopen(event.entity, event)

        private fun reopen(
            actor: Entity,
            event: Cancellable,
        ) {
            if (actor.uniqueId == pending.uniqueId) {
                sawCancellation = event.isCancelled
                event.isCancelled = false
            }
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

    @Test
    fun reservationsAndConflictsEndAtTickOrShutdownAndStayWithTheOriginalSession() {
        val uses = ProfileInventoryUses()
        val original = player(GameMode.SURVIVAL)
        val replacement = player(GameMode.SURVIVAL, original.uniqueId)
        uses.beginPlacement(original)
        assertTrue(original in uses)
        assertFalse(uses.placementConflicted(original))
        assertFalse(uses.recordSwitchConflictIfReserved(replacement))
        assertTrue(uses.recordSwitchConflictIfReserved(original))
        assertTrue(uses.placementConflicted(original))
        uses.onTickEnd(ServerTickEndEvent(1, 0.0, 0))
        assertFalse(original in uses)
        assertFalse(uses.placementConflicted(original))

        uses.begin(replacement)
        assertTrue(uses.recordSwitchConflictIfReserved(replacement))
        uses.clear()
        assertFalse(replacement in uses)
        assertFalse(uses.placementConflicted(replacement))
    }

    private fun player(
        mode: GameMode,
        id: UUID = UUID.randomUUID(),
    ): Player {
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

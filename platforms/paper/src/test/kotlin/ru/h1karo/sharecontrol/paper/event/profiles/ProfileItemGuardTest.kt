// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.profiles

import org.bukkit.GameMode
import org.bukkit.World
import org.bukkit.entity.AbstractArrow
import org.bukkit.entity.Item
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerEditBookEvent
import org.bukkit.event.player.PlayerItemHeldEvent
import org.bukkit.event.player.PlayerPickupArrowEvent
import org.bukkit.inventory.meta.BookMeta
import org.bukkit.plugin.EventExecutor
import org.bukkit.plugin.Plugin
import org.bukkit.plugin.RegisteredListener
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import ru.h1karo.sharecontrol.core.profiles.ProfileAccess
import ru.h1karo.sharecontrol.core.profiles.ProfileState
import ru.h1karo.sharecontrol.paper.config.ConfigurationState
import ru.h1karo.sharecontrol.paper.config.WorldPolicyConfigReader
import java.lang.reflect.Proxy
import java.util.UUID

internal class ProfileItemGuardTest {
    @Test
    fun blocksPendingAndRestrictedCreativePlayersOnTheRegisteredSlotChangePath() {
        val pending = player(GameMode.SURVIVAL)
        val restrictedCreative = player(GameMode.CREATIVE)
        val ready = player(GameMode.SURVIVAL)
        val settings = ConfigurationState()
        settings.publish(
            WorldPolicyConfigReader().read(
                """
                config-version: 1
                defaults: {}
                worlds:
                  restricted:
                    creative-admission: false
                """.trimIndent(),
            ),
        )
        val profiles =
            ProfileAccess { id ->
                val blocked = id == pending.uniqueId
                val mode = if (id == restrictedCreative.uniqueId) GameMode.CREATIVE else GameMode.SURVIVAL
                ProfileState(mode.profileMode(), !blocked, blocked)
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
        val settings = ConfigurationState()
        val profiles =
            ProfileAccess { id ->
                val blocked = id == pending.uniqueId
                ProfileState(GameMode.SURVIVAL.profileMode(), !blocked, blocked)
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
    fun blocksBookEditsDuringTransitionsButAllowsReadyPlayersToEdit() {
        val pending = player(GameMode.SURVIVAL)
        val ready = player(GameMode.SURVIVAL)
        val settings = ConfigurationState()
        val profiles =
            ProfileAccess { id ->
                val blocked = id == pending.uniqueId
                ProfileState(GameMode.SURVIVAL.profileMode(), !blocked, blocked)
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

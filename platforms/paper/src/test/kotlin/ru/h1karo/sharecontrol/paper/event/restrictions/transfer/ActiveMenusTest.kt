// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.restrictions.transfer

import org.bukkit.GameMode
import org.bukkit.World
import org.bukkit.entity.Player
import org.bukkit.inventory.InventoryView
import org.bukkit.scheduler.BukkitTask
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import ru.h1karo.sharecontrol.core.profiles.ProfileAccess
import ru.h1karo.sharecontrol.core.profiles.ProfileMode
import ru.h1karo.sharecontrol.core.profiles.ProfileState
import ru.h1karo.sharecontrol.paper.access.PaperAccess
import ru.h1karo.sharecontrol.paper.config.PluginSettings
import ru.h1karo.sharecontrol.paper.config.PluginSettingsSnapshot
import java.lang.reflect.Proxy
import java.util.UUID

internal class ActiveMenusTest {
    private val callbacks = mutableListOf<Runnable>()
    private val cancelled = mutableListOf<Runnable>()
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
    private var closes = 0
    private var current = view()
    private val owner = player()
    private val settings =
        object : PluginSettings {
            override val current = PluginSettingsSnapshot.recovery()
        }
    private val profiles =
        ProfileAccess {
            ProfileState.admitted(ProfileMode.SURVIVAL)
        }
    private val access = TransferAccess(profiles, settings, PaperAccess({ _, _ -> error("permission") }, { null }))
    private val menus =
        ActiveMenus(access) { callback ->
            callbacks += callback
            proxy(BukkitTask::class.java) {
                check(it == "cancel")
                cancelled += callback
                Unit
            }
        }

    @Test
    fun onlyTheCurrentRequestCanCloseAReopenedView() {
        menus.opened(owner, current)
        menus.closeLater(owner, current)
        menus.closeLater(owner, current)
        val old = callbacks.single()
        menus.closed(current)
        assertEquals(listOf(old), cancelled)

        menus.opened(owner, current)
        menus.closeLater(owner, current)
        old.run()
        assertTrue(menus.isClosing(current))
        assertEquals(0, closes)

        callbacks.last().run()
        assertFalse(menus.isClosing(current))
        assertEquals(1, closes)
    }

    @Test
    fun untrackedViewNeedsOpeningEvidenceForWorldChangeAndCrafterSweep() {
        assertFalse(menus.openedInAnotherWorld(current, owner))
        menus.onSharedWorldChange(owner, current)
        assertEquals(0, closes)
        callbacks.single().run()
        assertEquals(1, closes)

        current = view()
        menus.trackCrafter(current)
        menus.closeDeniedCrafters()
        assertEquals(2, closes)
    }

    @Test
    fun worldChangeInvalidatesOnlyTheOldSharedView() {
        val old = current
        menus.opened(owner, old)
        worldId = UUID.randomUUID()
        assertTrue(menus.openedInAnotherWorld(old, owner))
        menus.onSharedWorldChange(owner, current)
        current = view()
        menus.opened(owner, current)
        menus.onSharedWorldChange(owner, current)
        callbacks.single().run()
        assertFalse(menus.openedInAnotherWorld(current, owner))
        assertEquals(0, closes)
    }

    @Test
    fun quittingSessionCannotCancelAReplacementWithTheSameUuid() {
        val replacement = player()
        val old = current
        menus.closeLater(owner, old)
        current = view()
        menus.closeLater(replacement, current)
        menus.quit(owner)
        assertEquals(listOf(callbacks.first()), cancelled)
        callbacks.forEach(Runnable::run)
        assertEquals(1, closes)
    }

    @Test
    fun quitAndDisableInvalidateCallbacksEvenIfTheViewStillMatches() {
        menus.closeLater(owner, current)
        menus.quit(owner)
        callbacks.single().run()
        menus.closeLater(owner, current)
        menus.clear()
        callbacks.last().run()
        assertEquals(callbacks, cancelled)
        assertFalse(menus.isClosing(current))
        assertEquals(0, closes)
    }

    @Test
    fun crafterChecksOnlyTheCurrentSessionAndStopsAfterClear() {
        menus.opened(owner, current)
        menus.trackCrafter(current)
        menus.closeDeniedCrafters()
        assertEquals(0, closes)

        worldId = UUID.randomUUID()
        menus.closeDeniedCrafters()
        menus.closeDeniedCrafters()
        assertEquals(1, closes)

        menus.opened(owner, current)
        menus.trackCrafter(current)
        menus.clear()
        worldId = UUID.randomUUID()
        menus.closeDeniedCrafters()
        assertEquals(1, closes)
    }

    private fun player(): Player =
        proxy(Player::class.java) {
            when (it) {
                "getUniqueId" -> id
                "getGameMode" -> GameMode.SURVIVAL
                "isOnline" -> true
                "getOpenInventory" -> current
                "getWorld" -> world
                "closeInventory" -> closes++
                else -> error(it)
            }
        }

    private fun view(): InventoryView =
        proxy(InventoryView::class.java) {
            check(it == "getPlayer")
            owner
        }

    private fun <T> proxy(
        type: Class<T>,
        read: (String) -> Any,
    ): T =
        type.cast(
            Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { instance, method, args ->
                when (method.name) {
                    "hashCode" -> System.identityHashCode(instance)
                    "equals" -> instance === args?.firstOrNull()
                    else -> read(method.name)
                }
            },
        )
}

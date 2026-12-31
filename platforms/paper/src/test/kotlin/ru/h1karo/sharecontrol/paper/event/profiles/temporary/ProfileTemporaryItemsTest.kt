// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.profiles.temporary

import org.bukkit.GameMode
import org.bukkit.NamespacedKey
import org.bukkit.Server
import org.bukkit.entity.Player
import org.bukkit.inventory.Inventory
import org.bukkit.inventory.InventoryView
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.PlayerInventory
import org.bukkit.persistence.PersistentDataContainer
import org.bukkit.plugin.Plugin
import org.bukkit.scheduler.BukkitScheduler
import org.bukkit.scheduler.BukkitTask
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import ru.h1karo.sharecontrol.core.profiles.ProfileAccess
import ru.h1karo.sharecontrol.core.profiles.ProfileMode
import ru.h1karo.sharecontrol.core.profiles.ProfileState
import ru.h1karo.sharecontrol.paper.config.PluginSettings
import ru.h1karo.sharecontrol.paper.event.profiles.access.ProfileActionGuard
import ru.h1karo.sharecontrol.paper.storage.profiles.TemporaryItemStore
import java.lang.reflect.Proxy
import java.util.UUID
import java.util.logging.LogRecord
import java.util.logging.Logger

internal class ProfileTemporaryItemsTest {
    @Test
    fun onlyTheCurrentSessionCanRecoverItsQueue() {
        val fixture = Recovery()
        val previous = fixture.player
        fixture.items.schedule(previous)
        fixture.player = fixture.newSession()
        fixture.items.schedule(fixture.player)
        fixture.items.schedule(fixture.player)

        fixture.tick()
        assertNull(fixture.slot)
        assertTrue(fixture.queued)

        fixture.tick()
        assertSame(fixture.stack, fixture.slot)
        assertFalse(fixture.queued)
        assertTrue(fixture.tasks.isEmpty())
    }

    @Test
    fun failedQueueRemovalRestoresStorageAndAllowsOneRetry() {
        val fixture = Recovery()
        fixture.failWrite = true
        fixture.recover()

        assertNull(fixture.slot)
        assertTrue(fixture.queued)
        assertSame(fixture.writeFailure, fixture.failures.single())

        fixture.failWrite = false
        fixture.recover()
        fixture.items.schedule(fixture.player)
        assertTrue(fixture.tasks.isEmpty())
        assertSame(fixture.stack, fixture.slot)
        assertFalse(fixture.queued)
    }

    @Test
    fun rollbackFailureKeepsTheOriginalFailureAndRecoveryEvidence() {
        val fixture = Recovery()
        fixture.failWrite = true
        fixture.recover()
        assertNull(fixture.slot)
        assertSame(fixture.writeFailure, fixture.failures.single())

        fixture.failRollback = true
        fixture.recover()

        assertEquals(2, fixture.failures.size)
        val diagnostic = fixture.failures.last()
        assertSame(fixture.writeFailure, diagnostic.cause)
        assertSame(fixture.rollbackFailure, diagnostic.suppressed.single())
        assertTrue(fixture.writeFailure.suppressed.isEmpty())
        assertTrue(fixture.queued)
    }

    @Test
    fun nestedClearAndFailedArchiveKeepConflictingEvidence() {
        val fixture = Recovery()
        verifyFailedArchive(fixture)
    }

    @Test
    fun repeatedProviderExceptionStillIdentifiesTheFailedArchive() {
        val fixture = Recovery()
        fixture.archiveFailure = fixture.writeFailure
        verifyFailedArchive(fixture)
    }

    private fun verifyFailedArchive(fixture: Recovery) {
        fixture.failWrite = true
        fixture.cursor = fixture.stack
        assertThrows<ProfileTemporaryItems.SettlementFailure> {
            fixture.items.retain(fixture.player, ProfileMode.SURVIVAL)
        }

        assertSame(fixture.stack, fixture.cursor)
        val first = fixture.failures.single()
        assertSame(fixture.writeFailure, first)

        fixture.onClear = {
            assertThrows<ProfileTemporaryItems.SettlementFailure> { fixture.items.discard(fixture.player) }
            fixture.items.retain(fixture.player, ProfileMode.SURVIVAL)
            fixture.viewOpen = false
        }

        assertThrows<ProfileTemporaryItems.SettlementFailure> {
            fixture.items.retain(fixture.player, ProfileMode.SURVIVAL)
        }

        assertTrue(fixture.queued)
        assertEquals(2, fixture.failures.size)
        val diagnostic = fixture.failures.last()
        assertSame(fixture.writeFailure, diagnostic.cause)
        assertSame(fixture.archiveFailure, diagnostic.suppressed.single())
        assertTrue(first.suppressed.isEmpty())
    }

    @Test
    fun rejectedSchedulingAllowsRetryWithoutRunningTheStaleTask() {
        val fixture = Recovery()
        fixture.rejectTask = true
        fixture.items.schedule(fixture.player)
        assertSame(fixture.rejection, fixture.failures.single())

        fixture.rejectTask = false
        fixture.items.schedule(fixture.player)
        fixture.tick()
        assertTrue(fixture.queued)
        assertNull(fixture.slot)

        fixture.tick()
        assertFalse(fixture.queued)
        assertSame(fixture.stack, fixture.slot)
    }

    @Test
    fun cancellationInvalidatesAnAlreadyScheduledRestore() {
        val fixture = Recovery()
        fixture.items.schedule(fixture.player)
        fixture.items.cancelScheduledRecovery()
        fixture.tick()

        assertNull(fixture.slot)
        assertTrue(fixture.queued)
    }

    @Test
    fun creativeDeathDiscardsTheCursorWithoutArchivingOrSchedulingRecovery() {
        val fixture = Recovery()
        fixture.queued = false
        fixture.cursor = fixture.stack

        fixture.items.discard(fixture.player)

        assertNull(fixture.cursor)
        assertFalse(fixture.queued)
        assertFalse(fixture.archived)
        assertTrue(fixture.tasks.isEmpty())
        assertTrue(fixture.failures.isEmpty())
    }

    @Test
    fun brokenWarningHandlerCannotRestoreCommittedManualItems() {
        val fixture = Recovery()
        fixture.cursor = fixture.stack
        fixture.failWarning = true

        fixture.items.retain(fixture.player, null)
        assertTrue(fixture.archived)
        assertNull(fixture.cursor)
        assertTrue(fixture.queued)
    }

    private class Recovery {
        val stack: ItemStack =
            object : ItemStack() {
                override fun clone(): ItemStack = this

                override fun isEmpty(): Boolean = false
            }
        var slot: ItemStack? = null
        var cursor: ItemStack? = null
        var viewOpen = true
        var onClear: () -> Unit = {}
        var queued = true
        var archived = false
        var rejectTask = false
        var failWarning = false
        val rejection = IllegalStateException("scheduler rejected task")
        var failWrite = false
        var failRollback = false
        val writeFailure = IllegalStateException("queue write")
        val rollbackFailure = IllegalStateException("rollback")
        var archiveFailure = IllegalStateException("archive write")
        val failures = mutableListOf<Throwable>()
        val tasks = ArrayDeque<Runnable>()
        private val id = UUID.randomUUID()
        private val queue = NamespacedKey.fromString("sharecontrol:profiles_death_items_survival")
        private val logger =
            object : Logger("recovery", null) {
                override fun log(record: LogRecord) {
                    check(!failWarning)
                    failures += checkNotNull(record.thrown)
                }
            }
        private val data =
            proxy<PersistentDataContainer> { method, args ->
                when (method) {
                    "has" -> queued && args.first() == queue
                    "get" -> byteArrayOf(1)
                    "set", "remove" -> write(args.first())
                    else -> error(method)
                }
            }
        private val inventory =
            proxy<PlayerInventory> { method, args ->
                when (method) {
                    "getStorageContents" -> {
                        arrayOf(slot)
                    }

                    "addItem" -> {
                        check(slot == null)
                        slot = (args.single() as Array<*>).single() as ItemStack
                        hashMapOf<Int, ItemStack>()
                    }

                    "setStorageContents" -> {
                        if (failRollback) {
                            throw rollbackFailure
                        }

                        slot = (args.single() as Array<*>).single() as ItemStack?
                        null
                    }

                    else -> {
                        error(method)
                    }
                }
            }
        private val top = proxy<Inventory> { method, _ -> error(method) }
        private val view =
            proxy<InventoryView> { method, args ->
                when (method) {
                    "getTopInventory" -> {
                        top
                    }

                    "getCursor" -> {
                        cursor
                    }

                    "setCursor" -> {
                        cursor = args.single() as ItemStack?
                        onClear()
                    }

                    else -> {
                        error(method)
                    }
                }
            }
        var player = newSession()
        private val scheduler =
            proxy<BukkitScheduler> { method, args ->
                check(method == "runTask")
                tasks.addLast(args.last() as Runnable)
                if (rejectTask) {
                    throw rejection
                }

                proxy<BukkitTask> { name, _ -> error(name) }
            }
        private val server =
            proxy<Server> { method, _ ->
                when (method) {
                    "isStopping" -> false
                    "getPlayer" -> player
                    "getScheduler" -> scheduler
                    else -> error(method)
                }
            }
        private val plugin =
            proxy<Plugin> { method, _ ->
                when (method) {
                    "isEnabled" -> true
                    "getServer" -> server
                    "getLogger" -> logger
                    else -> error(method)
                }
            }
        private val profiles =
            ProfileAccess { ProfileState(ProfileMode.SURVIVAL, usableProfile = true, pendingOrQuarantined = false) }
        private val actions = ProfileActionGuard(profiles, proxy<PluginSettings> { name, _ -> error(name) })
        private val store =
            TemporaryItemStore.create(
                logger = { logger },
                serialize = { byteArrayOf(it.size.toByte()) },
                deserialize = { listOf(stack) },
            )
        val items = ProfileTemporaryItems(profiles, actions, plugin, store)

        fun newSession(): Player =
            proxy { method, args ->
                when (method) {
                    "getUniqueId" -> id
                    "isDead" -> false
                    "isOnline" -> true
                    "getGameMode" -> GameMode.SURVIVAL
                    "getPersistentDataContainer" -> data
                    "getInventory" -> inventory
                    "getOpenInventory" -> if (viewOpen) view else proxy<InventoryView> { name, _ -> error(name) }
                    "equals" -> (args.single() as? Player)?.uniqueId == id
                    "hashCode" -> id.hashCode()
                    else -> error(method)
                }
            }

        fun recover() {
            items.schedule(player)
            tick()
        }

        fun tick() = tasks.removeFirst().run()

        private fun write(key: Any?) {
            if (key != queue) {
                if (failWrite) {
                    throw archiveFailure
                }

                archived = true
                return
            }

            if (failWrite) {
                throw writeFailure
            }

            queued = false
        }

        private inline fun <reified T> proxy(crossinline call: (String, Array<out Any?>) -> Any?): T =
            T::class.java.cast(
                Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, args ->
                    call(method.name, args ?: emptyArray())
                },
            )
    }
}

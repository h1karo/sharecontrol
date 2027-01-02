// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.profiles.temporary

import org.bukkit.GameMode
import org.bukkit.NamespacedKey
import org.bukkit.Server
import org.bukkit.World
import org.bukkit.entity.Player
import org.bukkit.event.inventory.InventoryCloseEvent
import org.bukkit.inventory.CraftingInventory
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
import ru.h1karo.sharecontrol.paper.config.PluginConfigurationReader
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
        val fixture = Fixture()
        val previous = fixture.player
        fixture.recovery.schedule(previous)
        fixture.player = fixture.newSession()
        fixture.recovery.schedule(fixture.player)
        fixture.recovery.schedule(fixture.player)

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
        val fixture = Fixture()
        fixture.failWrite = true
        fixture.recover()

        assertNull(fixture.slot)
        assertTrue(fixture.queued)
        assertSame(fixture.writeFailure, fixture.failures.single())

        fixture.failWrite = false
        fixture.recover()
        fixture.recovery.schedule(fixture.player)
        assertTrue(fixture.tasks.isEmpty())
        assertSame(fixture.stack, fixture.slot)
        assertFalse(fixture.queued)
    }

    @Test
    fun rollbackFailureKeepsTheOriginalFailureAndRecoveryEvidence() {
        val fixture = Fixture()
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
        val fixture = Fixture()
        verifyFailedArchive(fixture)
    }

    @Test
    fun repeatedProviderExceptionStillIdentifiesTheFailedArchive() {
        val fixture = Fixture()
        fixture.archiveFailure = fixture.writeFailure
        verifyFailedArchive(fixture)
    }

    private fun verifyFailedArchive(fixture: Fixture) {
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
        val fixture = Fixture()
        fixture.rejectTask = true
        fixture.recovery.schedule(fixture.player)
        assertSame(fixture.rejection, fixture.failures.single())

        fixture.rejectTask = false
        fixture.recovery.schedule(fixture.player)
        fixture.tick()
        assertTrue(fixture.queued)
        assertNull(fixture.slot)

        fixture.tick()
        assertFalse(fixture.queued)
        assertSame(fixture.stack, fixture.slot)
    }

    @Test
    fun detachedRecoveryRejectsNewWorkAndRetiresTasksAcrossReattachment() {
        val fixture = Fixture()
        fixture.recovery.schedule(fixture.player)
        fixture.recovery.detach()
        fixture.recovery.schedule(fixture.player)
        assertEquals(1, fixture.tasks.size)

        fixture.recovery.attach()
        fixture.recovery.schedule(fixture.player)
        fixture.tick()
        assertTrue(fixture.queued)
        assertNull(fixture.slot)

        fixture.tick()
        assertSame(fixture.stack, fixture.slot)
        assertFalse(fixture.queued)
        assertTrue(fixture.tasks.isEmpty())
    }

    @Test
    fun cancellationInvalidatesAnAlreadyScheduledRestore() {
        val fixture = Fixture()
        fixture.recovery.schedule(fixture.player)
        fixture.recovery.detach()
        fixture.tick()

        assertNull(fixture.slot)
        assertTrue(fixture.queued)
    }

    @Test
    fun creativeDeathDiscardsTheCursorWithoutArchivingOrSchedulingRecovery() {
        val fixture = Fixture()
        fixture.bytes = null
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
        val fixture = Fixture()
        fixture.cursor = fixture.stack
        fixture.failWarning = true

        fixture.items.retain(fixture.player, null)
        assertTrue(fixture.archived)
        assertNull(fixture.cursor)
        assertTrue(fixture.queued)
    }

    @Test
    fun creativeKeepInventoryOwnsTheFailedDrainAcrossBothCloseHandlers() {
        val fixture = Fixture(ProfileMode.CREATIVE)
        val escaped = mutableListOf<Throwable>()
        fixture.prepareCrafting {
            fixture.matrix[1] = fixture.replacementStack
            runCatching { fixture.nestedOverflow() }.onFailure { escaped += it }
            runCatching { fixture.nestedClose() }.onFailure { escaped += it }
            assertTrue(fixture.failures.isEmpty())
        }

        val failure =
            assertThrows<ProfileTemporaryItems.SettlementFailure> {
                fixture.items.retain(fixture.player, ProfileMode.CREATIVE)
            }

        assertSame(failure.cause, fixture.failures.single())
        assertEquals("A temporary input changed during retention", failure.cause?.message)
        assertSame(fixture.stack, fixture.matrix[0])
        assertSame(fixture.replacementStack, fixture.matrix[1])
        assertFalse(fixture.archived)
        assertEquals(0, fixture.writes)
        assertTrue(fixture.tasks.isEmpty())
        assertEquals(emptyList<Throwable>(), escaped)
    }

    @Test
    fun aLaterSetterFailureDoesNotReplaceTheNestedFailure() {
        val fixture = Fixture(ProfileMode.CREATIVE)
        val later = IllegalStateException("setter failed after close")
        fixture.prepareCrafting {
            fixture.matrix[1] = fixture.replacementStack
            fixture.nestedClose()
            throw later
        }

        assertThrows<ProfileTemporaryItems.SettlementFailure> {
            fixture.items.retain(fixture.player, ProfileMode.CREATIVE)
        }

        val diagnostic = fixture.failures.single()
        assertEquals("A temporary input changed during retention", diagnostic.cause?.message)
        assertSame(later, diagnostic.suppressed.single())
        assertSame(fixture.stack, fixture.matrix[0])
        assertSame(fixture.replacementStack, fixture.matrix[1])
    }

    @Test
    fun nestedCreativeCloseDrainsBeforeReturnEvenWithFreeSpaceAndOnlyTheOwnerQueues() {
        val fixture = Fixture(ProfileMode.CREATIVE)
        fixture.bytes = null
        fixture.prepareCrafting {
            fixture.nestedOverflow()
            assertNull(fixture.matrix[1])
            fixture.nestedClose()
            assertEquals(0, fixture.writes)
        }

        fixture.items.retain(fixture.player, ProfileMode.CREATIVE)

        assertEquals(1, fixture.writes)
        assertEquals(listOf(1.toByte(), 2.toByte()), fixture.bytes?.toList())
        assertTrue(fixture.tasks.isEmpty())
        assertTrue(fixture.failures.isEmpty())
    }

    @Test
    fun nestedCloseCannotScheduleAnOldQueueWhenBothNewWritesFail() {
        val fixture = Fixture(ProfileMode.CREATIVE)
        fixture.failWrite = true
        fixture.cursor = fixture.extra
        fixture.onClear = fixture::nestedClose

        fixture.closeOverflow()

        assertEquals(2, fixture.writes)
        assertSame(fixture.extra, fixture.cursor)
        assertSame(fixture.extra, fixture.slot)
        assertEquals(listOf(1.toByte()), fixture.bytes?.toList())
        assertTrue(fixture.tasks.isEmpty())
        assertFalse(fixture.archived)
    }

    @Test
    fun secondBatchRefusalLeavesOnlyTheFirstBatchPayable() {
        val fixture = Fixture(ProfileMode.CREATIVE)
        fixture.bytes = null
        fixture.cursor = fixture.stack
        fixture.onClear = fixture::nestedClose
        fixture.afterWrite = {
            fixture.cursor = fixture.extra
            fixture.failWrite = true
        }

        fixture.closeOverflow()

        assertEquals(2, fixture.writes)
        assertEquals(1, fixture.tasks.size)
        assertSame(fixture.extra, fixture.cursor)
        fixture.failWrite = false
        fixture.slot = null
        fixture.tick()
        assertSame(fixture.stack, fixture.slot)
        assertSame(fixture.extra, fixture.cursor)
        assertFalse(fixture.queued)
        assertTrue(fixture.tasks.isEmpty())
    }

    @Test
    fun replacingTheViewDuringAuthorizationStopsTheRetry() {
        val fixture = Fixture(ProfileMode.CREATIVE)
        fixture.bytes = null
        fixture.cursor = fixture.stack
        fixture.afterWrite = { fixture.cursor = fixture.extra }

        fixture.closeOverflow {
            fixture.viewOpen = false
            true
        }

        assertSame(fixture.extra, fixture.cursor)
        assertSame(fixture.replacement, fixture.player.openInventory)
        assertSame(fixture.replacementStack, fixture.replacement.cursor)
        assertEquals(1, fixture.writes)
        assertEquals(listOf(1.toByte()), fixture.bytes?.toList())
        assertEquals(1, fixture.tasks.size)
    }

    @Test
    fun deliveryRequiresAnEnabledPluginAndALivingPlayerAtExecution() {
        val fixture = Fixture()
        fixture.recovery.schedule(fixture.player)
        fixture.enabled = false
        fixture.tick()
        assertTrue(fixture.queued)
        assertNull(fixture.slot)

        fixture.enabled = true
        fixture.recovery.schedule(fixture.player)
        fixture.dead = true
        fixture.tick()
        assertTrue(fixture.queued)
        assertNull(fixture.slot)

        fixture.dead = false
        fixture.recover()
        assertSame(fixture.stack, fixture.slot)
        assertFalse(fixture.queued)
    }

    @Test
    fun partialDeliveryReplacesTheQueueWithOnlyTheRemainder() {
        val fixture = Fixture()
        fixture.bytes = byteArrayOf(2, 1)
        fixture.recover()

        assertSame(fixture.extra, fixture.slot)
        assertEquals(listOf(1.toByte()), fixture.bytes?.toList())
        fixture.slot = null
        fixture.recover()
        assertSame(fixture.stack, fixture.slot)
        assertFalse(fixture.queued)
    }

    private class Fixture(
        mode: ProfileMode = ProfileMode.SURVIVAL,
    ) {
        private val gameMode = GameMode.valueOf(mode.name)
        val stack = input()
        val extra = input()

        private fun input(): ItemStack =
            object : ItemStack() {
                override fun clone(): ItemStack = this

                override fun isEmpty(): Boolean = false

                override fun getMaxStackSize(): Int = 64

                override fun getAmount(): Int = 1

                override fun equals(other: Any?): Boolean = this === other

                override fun hashCode(): Int = System.identityHashCode(this)
            }

        var slot: ItemStack? = null
        var cursor: ItemStack? = null
        var enabled = true
        var dead = false
        var viewOpen = true
        var onClear: () -> Unit = {}
        var bytes: ByteArray? = byteArrayOf(1)
        val queued: Boolean get() = bytes != null
        var writes = 0
        var afterWrite: () -> Unit = {}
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
        private val queue = NamespacedKey.fromString("sharecontrol:profiles_death_items_${mode.name.lowercase()}")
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
                    "get" -> bytes
                    "set" -> write(args.first(), args.last() as ByteArray)
                    "remove" -> write(args.first(), null)
                    else -> error(method)
                }
            }
        private val inventory =
            proxy<PlayerInventory> { method, args ->
                when (method) {
                    "getMaxStackSize" -> {
                        64
                    }

                    "getStorageContents" -> {
                        if (matrix.isEmpty()) arrayOf(slot) else arrayOf(slot, null)
                    }

                    "addItem" -> {
                        val incoming = (args.single() as Array<*>).single() as ItemStack
                        if (slot == null) {
                            slot = incoming
                            hashMapOf<Int, ItemStack>()
                        } else {
                            hashMapOf(0 to incoming)
                        }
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
        var matrix = emptyArray<ItemStack?>()
        private var onFirstInputCleared: () -> Unit = {}

        fun prepareCrafting(onClear: () -> Unit) {
            matrix = arrayOf(stack, extra)
            onFirstInputCleared = onClear
        }

        private val top =
            proxy<CraftingInventory> { method, args ->
                when (method) {
                    "getMatrix" -> {
                        matrix
                    }

                    "getItem" -> {
                        matrix[(args.first() as Int) - 1]
                    }

                    "setItem" -> {
                        val index = (args.first() as Int) - 1
                        matrix[index] = args.last() as ItemStack?
                        if (index == 0 && matrix[index] == null) {
                            onFirstInputCleared()
                        }
                    }

                    else -> {
                        error(method)
                    }
                }
            }
        private val view =
            proxy<InventoryView> { method, args ->
                when (method) {
                    "getPlayer" -> {
                        player
                    }

                    "getTopInventory" -> {
                        top
                    }

                    "getCursor" -> {
                        cursor
                    }

                    "setCursor" -> {
                        cursor = args.single() as ItemStack?
                        if (cursor == null) {
                            onClear()
                        }
                    }

                    else -> {
                        error(method)
                    }
                }
            }
        val replacementStack = input()
        val replacement =
            proxy<InventoryView> { method, _ ->
                when (method) {
                    "getCursor" -> replacementStack
                    else -> error("Unexpected operation on the replacement view: $method")
                }
            }
        var player: Player = newSession()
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
                    "isEnabled" -> enabled
                    "getServer" -> server
                    "getLogger" -> logger
                    else -> error(method)
                }
            }
        private val profiles =
            ProfileAccess { ProfileState.admitted(mode) }
        private val world = proxy<World> { method, _ -> if (method == "getName") "test" else error(method) }
        private val settings =
            object : PluginSettings {
                override val current = PluginConfigurationReader().read("config-version: 1\ndefaults: {}\nworlds: {}")
            }
        private val actions = ProfileActionGuard(profiles, settings)
        private val store =
            TemporaryItemStore.create(
                logger = { logger },
                serialize = { items -> items.map { if (it === stack) 1.toByte() else 2.toByte() }.toByteArray() },
                deserialize = { bytes -> bytes.map { if (it.toInt() == 1) stack else extra } },
            )
        val recovery = TemporaryItemRecovery(profiles, actions, plugin, store)
        val items = ProfileTemporaryItems(plugin, store, recovery)

        init {
            recovery.attach()
        }

        fun nestedOverflow() {
            items.closeCreativeOverflow(player, view, scheduleRecovery = true) { error("Unexpected retry") }
        }

        fun nestedClose() {
            val listener = TemporaryItemListener(profiles, actions, plugin, items, recovery)
            listener.onClose(InventoryCloseEvent(view, InventoryCloseEvent.Reason.PLAYER))
            assertTrue(tasks.isEmpty())
        }

        fun closeOverflow(authorizeRetry: () -> Boolean = { true }) {
            slot = extra
            items.closeCreativeOverflow(player, view, scheduleRecovery = true, authorizeRetry = authorizeRetry)
        }

        fun newSession(): Player =
            proxy { method, args ->
                when (method) {
                    "getUniqueId" -> id
                    "isDead" -> dead
                    "isOnline" -> true
                    "getGameMode" -> gameMode
                    "getWorld" -> world
                    "getPersistentDataContainer" -> data
                    "getInventory" -> inventory
                    "getOpenInventory" -> if (viewOpen) view else replacement
                    "equals" -> (args.single() as? Player)?.uniqueId == id
                    "hashCode" -> id.hashCode()
                    else -> error(method)
                }
            }

        fun recover() {
            recovery.schedule(player)
            tick()
        }

        fun tick() = tasks.removeFirst().run()

        private fun write(
            key: Any?,
            value: ByteArray?,
        ) {
            if (key != queue) {
                if (failWrite) {
                    throw archiveFailure
                }

                archived = true
                return
            }

            writes++
            if (failWrite) {
                throw writeFailure
            }

            bytes = value
            if (value != null) {
                afterWrite()
            }
        }

        private inline fun <reified T> proxy(crossinline call: (String, Array<out Any?>) -> Any?): T =
            T::class.java.cast(
                Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, args ->
                    call(method.name, args ?: emptyArray())
                },
            )
    }
}

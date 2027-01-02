// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.profiles.admission

import net.kyori.adventure.text.Component
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.NamespacedKey
import org.bukkit.World
import org.bukkit.entity.Player
import org.bukkit.event.player.PlayerChangedWorldEvent
import org.bukkit.event.player.PlayerGameModeChangeEvent
import org.bukkit.event.player.PlayerGameModeChangeEvent.Cause
import org.bukkit.event.player.PlayerJoinEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.event.player.PlayerQuitEvent.QuitReason
import org.bukkit.event.player.PlayerTeleportEvent
import org.bukkit.inventory.Inventory
import org.bukkit.inventory.InventoryView
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.PlayerInventory
import org.bukkit.persistence.PersistentDataType
import org.junit.jupiter.api.Assertions.assertFalse
import ru.h1karo.sharecontrol.core.profiles.inventory.InventorySnapshot
import ru.h1karo.sharecontrol.paper.event.profiles.TestProfileEvents
import ru.h1karo.sharecontrol.paper.event.profiles.proxy
import ru.h1karo.sharecontrol.paper.testing.TestPersistentData
import java.lang.reflect.Proxy
import java.util.UUID

internal class ModePlayer(
    private val playerId: UUID,
    initialMode: GameMode,
    initialWorld: String,
    private val events: TestProfileEvents,
) {
    val replies = mutableListOf<Component>()
    val kicks = mutableListOf<Component>()
    var locale = "en"
    var online = true
    var mode = initialMode
        private set
    var level = INITIAL_LEVEL
        private set
    var slot = INITIAL_SLOT
        private set
    var inventoryWrites = 0
        private set
    private var items = arrayOfNulls<ItemStack>(INVENTORY_SIZE)
    private var progress = 0f
    var experience = INITIAL_EXPERIENCE
        private set
    private var world = createWorld(initialWorld)
    var onClose: () -> Unit = {}
    var inventoryReads = 0
        private set
    var activeItem = false
    var onUseFinished: () -> Unit = {}
    var dead = false
    private val data by lazy { TestPersistentData().container() }
    val protectedDeath: Boolean
        get() = data.has(deathKey)

    var onEffectRead: () -> Unit = {}
    var reportEffectsAfterRemoval = false
    private var effectReads = 0

    private val inventory by lazy {
        proxy(PlayerInventory::class.java) { method, args ->
            when (method) {
                "getSize" -> items.size
                "getContents" -> readInventory()
                "setContents" -> replaceInventory(args.single())
                "getHeldItemSlot" -> slot
                "setHeldItemSlot" -> slot = args.single() as Int
                else -> error("Unexpected inventory call: $method")
            }
        }
    }
    private val emptyTop by lazy {
        proxy(Inventory::class.java) { method, _ ->
            check(method == "getContents") { "Unexpected top inventory call: $method" }
            emptyArray<ItemStack>()
        }
    }
    private val view by lazy {
        proxy(InventoryView::class.java) { method, _ ->
            when (method) {
                "getCursor" -> null
                "getTopInventory" -> emptyTop
                else -> error("Unexpected inventory view call: $method")
            }
        }
    }

    val player: Player by lazy { createPlayer() }

    private fun createPlayer(): Player =
        playerProxy { method, args ->
            when (method) {
                "equals" -> (args.single() as? Player)?.uniqueId == playerId
                "hashCode" -> playerId.hashCode()
                "getUniqueId" -> playerId
                "getPersistentDataContainer" -> data
                "isOnline" -> online
                "getGameMode" -> mode
                "setGameMode" -> changeMode(args.single() as GameMode, Cause.PLUGIN)
                "getWorld" -> world
                "kick" -> kicks.add(args.first() as Component)
                "getLocale" -> locale
                "sendMessage" -> replies.add(args.single() as Component)
                "isDead" -> dead
                else -> inventoryCall(method, args)
            }
        }

    private val inventoryCall: (String, Array<out Any?>) -> Any? = { method, args ->
        when (method) {
            "getInventory" -> inventory
            "getOpenInventory" -> view
            "getLevel" -> level
            "setLevel" -> level = args.single() as Int
            "getExp" -> progress
            "setExp" -> progress = args.single() as Float
            "getTotalExperience" -> experience
            "setTotalExperience" -> experience = args.single() as Int
            "getActivePotionEffects" -> readEffects()
            "closeInventory" -> onClose()
            "clearActiveItem" -> stopUsingItem()
            else -> error("Unexpected player call: $method")
        }
    }

    private fun stopUsingItem() {
        if (activeItem) {
            activeItem = false
            onUseFinished()
        }
    }

    private fun playerProxy(call: (String, Array<out Any?>) -> Any?): Player {
        val type = Player::class.java
        val instance =
            Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { _, method, args ->
                call(method.name, args ?: emptyArray())
            }
        return type.cast(instance)
    }

    fun changeMode(
        requested: GameMode,
        cause: Cause,
    ): Boolean {
        val event = PlayerGameModeChangeEvent(player, requested, cause, null)
        events.dispatch(event)
        if (!event.isCancelled) {
            mode = requested
        }

        return !event.isCancelled
    }

    fun teleport(destination: World) {
        val event = teleportEvent(destination)
        events.dispatch(event)
        assertFalse(event.isCancelled)
        enterWorld(destination)
    }

    fun cancelTeleport(destination: World) {
        val event = teleportEvent(destination)
        event.isCancelled = true
        events.dispatch(event)
    }

    private fun teleportEvent(destination: World): PlayerTeleportEvent {
        val from = Location(player.world, 0.0, 64.0, 0.0)
        val to = Location(destination, 0.0, 64.0, 0.0)
        return PlayerTeleportEvent(player, from, to, PlayerTeleportEvent.TeleportCause.PLUGIN)
    }

    fun enterOrdinaryWorld() = enterWorld(createWorld("ordinary"))

    fun enterRestrictedWorld() = enterWorld(createWorld("restricted"))

    fun enterWorld(destination: World) {
        val from = world
        world = destination
        events.dispatch(PlayerChangedWorldEvent(player, from))
    }

    fun protectExperience(value: IntArray = intArrayOf(level, progress.toRawBits(), experience)) {
        data.set(deathKey, PersistentDataType.INTEGER_ARRAY, value.copyOf())
    }

    fun resetOnRespawn() {
        dead = false
        level = 0
        experience = 0
    }

    fun disconnect() {
        events.dispatch(PlayerQuitEvent(player, Component.empty(), QuitReason.DISCONNECTED))
        online = false
    }

    fun rejoin() {
        online = true
        events.dispatch(PlayerJoinEvent(player, Component.empty()))
    }

    // A server test exercises the actual removal veto. This fixture models the effect check after removal
    // without initializing Paper's potion registry. The remaining effect is only checked for presence.
    private fun readEffects(): List<Any> {
        onEffectRead()
        effectReads++
        return if (reportEffectsAfterRemoval && effectReads > 1) listOf(Any()) else emptyList()
    }

    private fun readInventory(): Array<ItemStack?> {
        inventoryReads++
        return items.copyOf()
    }

    @Suppress("UNCHECKED_CAST")
    private fun replaceInventory(contents: Any?) {
        items = (contents as Array<ItemStack?>).copyOf()
        inventoryWrites++
    }

    fun createWorld(name: String): World {
        val id = UUID.randomUUID()
        return proxy(World::class.java) { method, _ ->
            when (method) {
                "getUID" -> id
                "getName" -> name
                else -> error("Unexpected world call: $method")
            }
        }
    }

    companion object {
        const val INITIAL_LEVEL = 7
        const val INITIAL_SLOT = 3
        const val INITIAL_EXPERIENCE = 91
        const val INVENTORY_SIZE = 41

        val deathKey = requireNotNull(NamespacedKey.fromString("sharecontrol:profiles_protected_death"))

        fun emptySnapshot(): InventorySnapshot = InventorySnapshot.empty(INVENTORY_SIZE)
    }
}

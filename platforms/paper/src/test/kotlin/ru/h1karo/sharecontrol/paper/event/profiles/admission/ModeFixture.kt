// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.profiles.admission

import com.destroystokyo.paper.event.player.PlayerPostRespawnEvent
import com.google.inject.AbstractModule
import com.google.inject.Guice
import com.google.inject.Provides
import com.google.inject.Singleton
import com.google.inject.multibindings.Multibinder
import net.kyori.adventure.text.Component
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.World
import org.bukkit.entity.Player
import org.bukkit.event.player.PlayerChangedWorldEvent
import org.bukkit.event.player.PlayerGameModeChangeEvent
import org.bukkit.event.player.PlayerGameModeChangeEvent.Cause
import org.bukkit.event.player.PlayerJoinEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.event.player.PlayerQuitEvent.QuitReason
import org.bukkit.event.player.PlayerRespawnEvent.RespawnReason
import org.bukkit.inventory.Inventory
import org.bukkit.inventory.InventoryView
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.PlayerInventory
import org.bukkit.persistence.PersistentDataContainer
import org.bukkit.plugin.Plugin
import ru.h1karo.sharecontrol.core.context.PlayerMode
import ru.h1karo.sharecontrol.core.profiles.PlayerProfiles
import ru.h1karo.sharecontrol.core.profiles.ProfilePermissions
import ru.h1karo.sharecontrol.core.profiles.ProfileRecord
import ru.h1karo.sharecontrol.core.profiles.ProfileState
import ru.h1karo.sharecontrol.core.profiles.inventory.InventorySnapshot
import ru.h1karo.sharecontrol.messages.LocaleSettings
import ru.h1karo.sharecontrol.messages.MessageDomain
import ru.h1karo.sharecontrol.messages.MessageService
import ru.h1karo.sharecontrol.messages.MessageSnapshotProvider
import ru.h1karo.sharecontrol.messages.catalog.MessageCatalogStore
import ru.h1karo.sharecontrol.messages.guice.MessagesModule
import ru.h1karo.sharecontrol.paper.access.PaperAccess
import ru.h1karo.sharecontrol.paper.access.PermissionProvider
import ru.h1karo.sharecontrol.paper.config.PluginConfigurationReader
import ru.h1karo.sharecontrol.paper.config.PluginSettings
import ru.h1karo.sharecontrol.paper.config.PluginSettingsSnapshot
import ru.h1karo.sharecontrol.paper.event.profiles.ProfileDeathListener
import ru.h1karo.sharecontrol.paper.event.profiles.TestProfileEvents
import ru.h1karo.sharecontrol.paper.event.profiles.access.ProfileActionGuard
import ru.h1karo.sharecontrol.paper.event.profiles.access.ProfileInventoryUses
import ru.h1karo.sharecontrol.paper.event.profiles.proxy
import ru.h1karo.sharecontrol.paper.event.profiles.temporary.ProfileTemporaryItems
import ru.h1karo.sharecontrol.paper.event.profiles.transition.ProfileCoordinator
import ru.h1karo.sharecontrol.paper.storage.profiles.TemporaryItemStore
import java.lang.reflect.Proxy
import java.util.UUID
import java.util.logging.Logger

internal class ModeFixture(
    initialMode: GameMode,
    deniedMode: PlayerMode? = null,
    val denied: MutableSet<PlayerMode> = mutableSetOf<PlayerMode>().apply { deniedMode?.let(::add) },
    initialWorld: String = "ordinary",
    private val joinImmediately: Boolean = true,
) {
    val records = MemoryProfiles()
    val events = TestProfileEvents()
    val replies = mutableListOf<Component>()
    val kicks = mutableListOf<Component>()
    var locale = "en"
    val logger: Logger = Logger.getAnonymousLogger()
    private val playerId: UUID = UUID.randomUUID()
    val profiles = ProfileCoordinator(records, logger)
    val inventoryUses = ProfileInventoryUses()
    private val queue = ArrayDeque<() -> Unit>()
    private var online = true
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
    private var world = world(initialWorld)
    var onClose: () -> Unit = {}
    var inventoryReads = 0
        private set
    var activeItem = false
    var dead = false
    var protectedDeath = false
    var protectedExperience = intArrayOf(INITIAL_LEVEL, 0.375f.toRawBits(), INITIAL_EXPERIENCE)

    private val data =
        proxy(PersistentDataContainer::class.java) { method, _ ->
            when (method) {
                "has" -> protectedDeath
                "get" -> protectedExperience
                "remove" -> protectedDeath = false
                else -> error("Unexpected PDC call: $method")
            }
        }

    var onEffectRead: () -> Unit = {}
    var reportEffectsAfterRemoval = false
    private var effectReads = 0

    private val inventory =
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
    private val emptyTop =
        proxy(Inventory::class.java) { method, _ ->
            check(method == "getContents") { "Unexpected top inventory call: $method" }
            emptyArray<ItemStack>()
        }
    private val view =
        proxy(InventoryView::class.java) { method, _ ->
            when (method) {
                "getCursor" -> null
                "getTopInventory" -> emptyTop
                else -> error("Unexpected inventory view call: $method")
            }
        }

    var player: Player = createPlayer()
        private set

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
            "clearActiveItem" -> activeItem = false
            else -> error("Unexpected player call: $method")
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

    fun replacePlayer() {
        player = createPlayer()
    }

    fun staleCallbacks(previous: Player) {
        admission.resume(previous)
        events.dispatch(PlayerQuitEvent(previous, Component.empty(), QuitReason.DISCONNECTED))
    }

    private val settings by lazy { createSettings() }
    private val admission by lazy { createAdmission(settings) }
    private val modes by lazy { ProfileModeListener(admission, settings) }

    fun runCase(scenario: (ModeFixture) -> Unit) {
        events.use {
            events.register(modes)
            if (joinImmediately) {
                rejoin()
            }

            scenario(this)
        }
    }

    private var replacement: PluginSettingsSnapshot? = null

    fun restrictCreativeInCurrentWorld() {
        val restricted =
            """
            config-version: 1
            defaults:
              creative-admission: false
            worlds: {}
            """.trimIndent()
        replacement = PluginConfigurationReader().read(restricted)
    }

    private fun createSettings(): PluginSettings =
        object : PluginSettings {
            override val current: PluginSettingsSnapshot
                get() = replacement ?: original

            private val original =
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

    private fun createAdmission(settings: PluginSettings): ProfileAdmission {
        val permissions = PlayerMode.entries.map(ProfilePermissions::forMode).associateBy { it.node }
        val access =
            PaperAccess(
                PermissionProvider { _, node -> denied.none { ProfilePermissions.forMode(it).node == node } },
                permissions::get,
            )

        return ProfileAdmission(profiles, settings, access, messages(), logger, inventoryUses) { _, task ->
            queue.addLast(task)
        }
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

    fun enterRestrictedWorld() {
        val from = world
        world = world("restricted")
        events.dispatch(PlayerChangedWorldEvent(player, from))
    }

    fun runNextTick() {
        queue.removeFirst().invoke()
    }

    fun resetOnRespawn() {
        profiles.beginRespawn(player)
        dead = false
        level = 0
        experience = 0
    }

    fun postDeathRespawn() {
        val actions = ProfileActionGuard(profiles, settings)
        val plugin = proxy(Plugin::class.java) { method, _ -> error("Unexpected plugin call: $method") }
        val store = TemporaryItemStore.create(logger = { logger })
        val temporary = ProfileTemporaryItems(profiles, actions, plugin, store)
        val listener = ProfileDeathListener(profiles, admission, actions, temporary)
        val spawn = Location(world, 0.0, 64.0, 0.0)
        val bedSpawn = false
        val anchorSpawn = false
        val missingRespawnBlock = false
        listener.onRespawn(
            PlayerPostRespawnEvent(player, spawn, bedSpawn, anchorSpawn, missingRespawnBlock, RespawnReason.DEATH),
        )
    }

    fun completeRespawn() {
        profiles.completeRespawn(player)
        admission.resume(player)
    }

    fun disconnect() {
        events.dispatch(PlayerQuitEvent(player, Component.empty(), QuitReason.DISCONNECTED))
        online = false
    }

    fun rejoin() {
        online = true
        events.dispatch(PlayerJoinEvent(player, Component.empty()))
    }

    fun hasScheduledTransition(): Boolean = queue.isNotEmpty()

    fun state(): ProfileState = profiles.state(playerId)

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

    private fun world(name: String): World {
        val id = UUID.randomUUID()
        return proxy(World::class.java) { method, _ ->
            when (method) {
                "getUID" -> id
                "getName" -> name
                else -> error("Unexpected world call: $method")
            }
        }
    }

    private fun messages(): MessageService {
        val injector =
            Guice.createInjector(
                MessagesModule(),
                object : AbstractModule() {
                    override fun configure() {
                        Multibinder
                            .newSetBinder(binder(), MessageDomain::class.java)
                            .addBinding()
                            .toInstance(ProfileMessages.domain)
                    }

                    @Provides
                    @Singleton
                    fun snapshots(store: MessageCatalogStore): MessageSnapshotProvider {
                        val snapshot = store.loadPackaged(LocaleSettings())
                        return MessageSnapshotProvider { snapshot }
                    }
                },
            )
        return injector.getInstance(MessageService::class.java)
    }

    class MemoryProfiles : PlayerProfiles {
        var beforeWrite: () -> Unit = {}
        var failWrites = false
        var failQuarantine = false
        var saved: ProfileRecord? = null
            private set
        var writes = 0
            private set
        var quarantined = false
            private set

        override fun read(playerId: UUID): PlayerProfiles.Read =
            if (quarantined) {
                PlayerProfiles.Read.Quarantined
            } else {
                saved?.let { PlayerProfiles.Read.Valid(it) } ?: PlayerProfiles.Read.Missing
            }

        override fun write(
            playerId: UUID,
            record: ProfileRecord,
        ) {
            beforeWrite()
            if (failWrites) {
                throw PlayerProfiles.SaveException(PlayerProfiles.SaveException.Reason.UNAVAILABLE)
            }

            saved = record
            writes++
        }

        override fun quarantine(playerId: UUID) {
            if (failQuarantine) {
                throw PlayerProfiles.SaveException(PlayerProfiles.SaveException.Reason.UNCONFIRMED)
            }

            quarantined = true
        }
    }

    companion object {
        const val INITIAL_LEVEL = 7
        const val INITIAL_SLOT = 3
        const val INITIAL_EXPERIENCE = 91
        const val INVENTORY_SIZE = 41

        fun emptySnapshot(): InventorySnapshot = InventorySnapshot.empty(INVENTORY_SIZE)
    }
}

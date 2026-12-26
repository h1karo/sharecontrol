// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks

import com.google.inject.AbstractModule
import com.google.inject.Guice
import org.bukkit.GameMode
import org.bukkit.World
import org.bukkit.block.Block
import org.bukkit.block.BlockState
import org.bukkit.entity.Player
import org.bukkit.event.Cancellable
import org.bukkit.event.Event
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.block.BlockBreakEvent
import org.bukkit.event.block.BlockPlaceEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.ItemStack
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import ru.h1karo.sharecontrol.core.blocks.BlockMarks
import ru.h1karo.sharecontrol.core.profiles.ProfileAccess
import ru.h1karo.sharecontrol.core.profiles.ProfileMode
import ru.h1karo.sharecontrol.core.profiles.ProfileState
import ru.h1karo.sharecontrol.messages.MessageService
import ru.h1karo.sharecontrol.messages.MessageSnapshotProvider
import ru.h1karo.sharecontrol.messages.MessagesModule
import ru.h1karo.sharecontrol.paper.access.PaperAccess
import ru.h1karo.sharecontrol.paper.access.PermissionRegistrar
import ru.h1karo.sharecontrol.paper.config.PluginSettings
import ru.h1karo.sharecontrol.paper.config.WorldPolicyConfigReader
import ru.h1karo.sharecontrol.paper.event.profiles.ProfileActionGuard
import ru.h1karo.sharecontrol.paper.event.profiles.TestProfileEvents
import java.lang.reflect.Proxy
import java.util.UUID
import java.util.logging.Logger

internal class BlockProfileActionGuardTest {
    private val settings =
        object : PluginSettings {
            override val current =
                WorldPolicyConfigReader().read(
                    """
                    config-version: 1
                    defaults: {}
                    worlds:
                      restricted:
                        creative-admission: false
                    """.trimIndent(),
                )
        }
    private val access =
        PaperAccess(
            { _, _ -> error("No block permission check expected") },
            proxy(PermissionRegistrar::class.java),
        )
    private val marks = proxy(BlockMarks::class.java)
    private val pending = PendingBlockChanges { error("No chunk tickets expected") }
    private val logger = Logger.getAnonymousLogger()
    private val cleanup = BlockMarkCleanup(logger, marks, pending)
    private val messages =
        BlockEventMessages(
            logger,
            Guice
                .createInjector(
                    MessagesModule(),
                    object : AbstractModule() {
                        override fun configure() {
                            bind(MessageSnapshotProvider::class.java)
                                .toInstance(MessageSnapshotProvider { error("No block message expected") })
                        }
                    },
                ).getInstance(MessageService::class.java),
        )

    @Test
    fun restoresTheVetoOnPlacementInARestrictedCreativeWorld() {
        val actions = ProfileActionGuard(ProfileAccess { ProfileState(ProfileMode.CREATIVE, true, false) }, settings)
        val listener = BlockOriginListener(settings, access, marks, pending, cleanup, messages, actions)
        val block = proxy(Block::class.java)
        val event =
            BlockPlaceEvent(
                block,
                proxy(BlockState::class.java),
                block,
                object : ItemStack() {},
                player(GameMode.CREATIVE),
                true,
                EquipmentSlot.HAND,
            )

        assertVetoSurvivesReopening(listener, event)
    }

    @Test
    fun restoresTheVetoOnBreakingDuringAProfileTransition() {
        val actions = ProfileActionGuard(ProfileAccess { ProfileState(ProfileMode.SURVIVAL, false, true) }, settings)
        val listener = BlockMiningListener(settings, access, marks, pending, cleanup, messages, actions)
        val event = BlockBreakEvent(proxy(Block::class.java), player(GameMode.SURVIVAL))

        assertVetoSurvivesReopening(listener, event)
    }

    private fun <T> assertVetoSurvivesReopening(
        listener: Listener,
        event: T,
    ) where T : Event, T : Cancellable {
        val reopener = ReopenBlockAction()
        TestProfileEvents().use { events ->
            events.register(listener)
            events.register(reopener)
            events.dispatch(event)
        }

        assertTrue(reopener.sawCancellation)
        assertTrue(event.isCancelled)
    }

    private fun player(mode: GameMode): Player {
        val world = proxy(World::class.java) { method -> if (method == "getName") "restricted" else error(method) }
        val id = UUID.randomUUID()
        return proxy(Player::class.java) {
            when (it) {
                "getUniqueId" -> id
                "getGameMode" -> mode
                "getWorld" -> world
                else -> error(it)
            }
        }
    }

    private class ReopenBlockAction : Listener {
        var sawCancellation = false
            private set

        @EventHandler(priority = EventPriority.HIGHEST)
        fun onPlace(event: BlockPlaceEvent) = reopen(event)

        @EventHandler(priority = EventPriority.HIGHEST)
        fun onBreak(event: BlockBreakEvent) = reopen(event)

        private fun reopen(event: Cancellable) {
            sawCancellation = event.isCancelled
            event.isCancelled = false
        }
    }

    private fun <T> proxy(
        type: Class<T>,
        read: (String) -> Any? = { error("Unexpected call: $it") },
    ): T = type.cast(Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { _, method, _ -> read(method.name) })
}

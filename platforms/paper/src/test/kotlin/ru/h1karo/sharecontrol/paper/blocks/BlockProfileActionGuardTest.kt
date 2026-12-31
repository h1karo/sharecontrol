// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks

import com.destroystokyo.paper.event.server.ServerTickEndEvent
import com.google.inject.AbstractModule
import com.google.inject.Guice
import org.bukkit.GameMode
import org.bukkit.Material
import org.bukkit.World
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.block.BlockState
import org.bukkit.entity.Player
import org.bukkit.event.Cancellable
import org.bukkit.event.Event
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.block.Action
import org.bukkit.event.block.BlockBreakEvent
import org.bukkit.event.block.BlockMultiPlaceEvent
import org.bukkit.event.block.BlockPlaceEvent
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.PlayerInventory
import org.bukkit.plugin.Plugin
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarkReadResult
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarks
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatches
import ru.h1karo.sharecontrol.core.blocks.marks.edit.InspectBlockMark
import ru.h1karo.sharecontrol.core.profiles.ProfileAccess
import ru.h1karo.sharecontrol.core.profiles.ProfileMode
import ru.h1karo.sharecontrol.core.profiles.ProfileState
import ru.h1karo.sharecontrol.messages.MessageService
import ru.h1karo.sharecontrol.messages.MessageSnapshotProvider
import ru.h1karo.sharecontrol.messages.guice.MessagesModule
import ru.h1karo.sharecontrol.paper.access.PaperAccess
import ru.h1karo.sharecontrol.paper.blocks.beds.BedOriginReader
import ru.h1karo.sharecontrol.paper.blocks.beds.refunds.PendingBedRefund
import ru.h1karo.sharecontrol.paper.blocks.beds.refunds.SaveBedRefund
import ru.h1karo.sharecontrol.paper.blocks.changes.events.BlockEventMessages
import ru.h1karo.sharecontrol.paper.blocks.changes.recovery.BlockMarkCleanup
import ru.h1karo.sharecontrol.paper.blocks.changes.recovery.RestoreBlockStates
import ru.h1karo.sharecontrol.paper.blocks.changes.reservations.PendingBlockChanges
import ru.h1karo.sharecontrol.paper.blocks.changes.reservations.PendingBlockLookup
import ru.h1karo.sharecontrol.paper.blocks.mining.BedBlockMining
import ru.h1karo.sharecontrol.paper.blocks.mining.BedMarkCleanup
import ru.h1karo.sharecontrol.paper.blocks.mining.BlockMiningListener
import ru.h1karo.sharecontrol.paper.blocks.placement.BlockPlacementListener
import ru.h1karo.sharecontrol.paper.blocks.placement.MultipartBlockPlacement
import ru.h1karo.sharecontrol.paper.blocks.placement.SingleBlockPlacement
import ru.h1karo.sharecontrol.paper.blocks.placement.items.PlacementItemChecks
import ru.h1karo.sharecontrol.paper.blocks.placement.items.PlacementItemUses
import ru.h1karo.sharecontrol.paper.blocks.testing.blockProxy
import ru.h1karo.sharecontrol.paper.config.PluginConfigurationReader
import ru.h1karo.sharecontrol.paper.config.PluginSettings
import ru.h1karo.sharecontrol.paper.event.profiles.TestProfileEvents
import ru.h1karo.sharecontrol.paper.event.profiles.access.ProfileActionGuard
import ru.h1karo.sharecontrol.paper.event.profiles.access.ProfileInventoryUses
import java.util.UUID
import java.util.logging.Logger

internal class BlockProfileActionGuardTest {
    private val settings =
        object : PluginSettings {
            override val current =
                PluginConfigurationReader().read(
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
            { null },
        )
    private val marks = blockProxy(BlockMarks::class.java)
    private val batches = blockProxy(BlockMarkBatches::class.java)
    private val pending = PendingBlockChanges(blockProxy(Plugin::class.java), PendingBlockLookup { false })
    private val logger = Logger.getAnonymousLogger()
    private val cleanup = BlockMarkCleanup(logger, marks, pending)
    private val restore = RestoreBlockStates(logger)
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
        val state = ProfileState(ProfileMode.CREATIVE, usableProfile = true, pendingOrQuarantined = false)
        val actions = ProfileActionGuard(ProfileAccess { state }, settings)
        val listener = placementListener(actions)
        val block = blockProxy(Block::class.java)
        val event =
            BlockPlaceEvent(
                block,
                blockProxy(BlockState::class.java),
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
        val state = ProfileState(ProfileMode.SURVIVAL, usableProfile = false, pendingOrQuarantined = true)
        val actions = ProfileActionGuard(ProfileAccess { state }, settings)
        val listener = miningListener(actions)
        val event = BlockBreakEvent(blockProxy(Block::class.java), player(GameMode.SURVIVAL))

        assertVetoSurvivesReopening(listener, event)
    }

    @Test
    fun keepsPreparedCompositePlacementVetoedAfterALateHighestListenerReopensIt() {
        val state = ProfileState(ProfileMode.SURVIVAL, usableProfile = true, pendingOrQuarantined = true)
        val actions = ProfileActionGuard(ProfileAccess { state }, settings)
        val listener = placementListener(actions)
        val event = compositePlace(player(GameMode.SURVIVAL))

        assertVetoSurvivesReopening(listener, event)
    }

    @Test
    fun keepsAnInitiallyCancelledQuarantinedCompositePlacementVetoedAfterReopen() {
        val state = ProfileState(null, usableProfile = false, pendingOrQuarantined = true)
        val actions = ProfileActionGuard(ProfileAccess { state }, settings)
        val listener = placementListener(actions)
        val event = compositePlace(player(GameMode.SURVIVAL))

        assertVetoSurvivesReopening(listener, event, initiallyCancelled = true)
    }

    @Test
    fun keepsAQuarantinedBedBreakVetoedAfterALateHighestListenerReopensIt() {
        val state = ProfileState(null, usableProfile = false, pendingOrQuarantined = true)
        val actions = ProfileActionGuard(ProfileAccess { state }, settings)
        val listener = miningListener(actions)
        val bed = blockProxy(Block::class.java) { if (it == "getType") Material.WHITE_BED else error(it) }
        val event = BlockBreakEvent(bed, player(GameMode.SURVIVAL))

        assertVetoSurvivesReopening(listener, event)
    }

    @Test
    fun allowsOrdinaryBreakForAReadySurvivalProfile() {
        val state = ProfileState(ProfileMode.SURVIVAL, usableProfile = true, pendingOrQuarantined = false)
        val actions = ProfileActionGuard(ProfileAccess { state }, settings)
        val readableMarks =
            blockProxy(BlockMarks::class.java) { method ->
                if (method == "read") BlockMarkReadResult.Unmarked else error("Unexpected call: $method")
            }
        val inventoryUses = ProfileInventoryUses()
        val listener = miningListener(actions, readableMarks, inventoryUses)
        val event = BlockBreakEvent(ordinaryStone(), player(GameMode.SURVIVAL))

        TestProfileEvents().use { events ->
            events.register(listener)
            events.dispatch(event)
        }

        assertFalse(event.isCancelled)
        assertTrue(event.player in inventoryUses)
        inventoryUses.onTickEnd(ServerTickEndEvent(1, 0.0, 0L))
        assertFalse(event.player in inventoryUses)
    }

    @Test
    fun keepsAnOrdinaryUseReservedUntilTheEndOfTheTick() {
        assertPlacementUseReservation(Action.RIGHT_CLICK_BLOCK, Material.STONE, ordinaryStone())
    }

    @Test
    fun reservesTheActualHandAfterAnInteractionSubstitutesThePlacementItem() {
        assertPlacementUseReservation(Action.RIGHT_CLICK_BLOCK, Material.LILY_PAD, ordinaryStone(), Material.STICK)
        assertPlacementUseReservation(Action.RIGHT_CLICK_AIR, Material.LILY_PAD, null, Material.STICK)
    }

    private fun assertPlacementUseReservation(
        action: Action,
        material: Material,
        clicked: Block?,
        originalMaterial: Material = material,
    ) {
        val state = ProfileState(ProfileMode.SURVIVAL, usableProfile = true, pendingOrQuarantined = false)
        val actions = ProfileActionGuard(ProfileAccess { state }, settings)
        val inventoryUses = ProfileInventoryUses()
        val itemUses = PlacementItemUses(NoRefunds, actions, inventoryUses, ItemChecks(material))
        val player = player(GameMode.SURVIVAL, fixtureStack(material))
        val event =
            PlayerInteractEvent(
                player,
                action,
                fixtureStack(originalMaterial),
                clicked,
                BlockFace.UP,
                EquipmentSlot.HAND,
            )

        placementListener(actions, itemUses).beforePlacement(event)
        assertTrue(player in inventoryUses)
        inventoryUses.onTickEnd(ServerTickEndEvent(1, 0.0, 0L))
        assertFalse(player in inventoryUses)
    }

    private fun placementListener(
        actions: ProfileActionGuard,
        itemUses: PlacementItemUses = PlacementItemUses(NoRefunds, actions, ProfileInventoryUses(), ItemChecks()),
    ): BlockPlacementListener {
        val single = SingleBlockPlacement(logger, marks, InspectBlockMark(marks), pending, cleanup)
        val multipart = MultipartBlockPlacement(batches, pending, restore, itemUses, messages, logger)
        return BlockPlacementListener(settings, access, pending, single, multipart, messages, actions, itemUses, logger)
    }

    private fun miningListener(
        actions: ProfileActionGuard,
        blockMarks: BlockMarks = marks,
        inventoryUses: ProfileInventoryUses = ProfileInventoryUses(),
    ): BlockMiningListener {
        val beds = BedOriginReader(batches, pending)
        val bedCleanup = BedMarkCleanup({ error("No bed cleanup expected") }, batches, pending)
        val mining = BedBlockMining(pending, restore, bedCleanup)
        return BlockMiningListener(
            settings,
            access,
            InspectBlockMark(blockMarks),
            pending,
            beds,
            mining,
            BlockMarkCleanup(logger, blockMarks, pending),
            messages,
            actions,
            inventoryUses,
        )
    }

    private class ItemChecks(
        private val material: Material? = null,
    ) : PlacementItemChecks {
        override fun isSameNativeStack(
            first: ItemStack,
            second: ItemStack,
        ): Boolean = first === second

        override fun isBlockItem(stack: ItemStack?): Boolean = stack?.type == checkNotNull(material)
    }

    private object NoRefunds : SaveBedRefund {
        override fun enqueue(refund: PendingBedRefund): Unit = error("Unexpected rollback")

        override fun record(
            player: Player,
            refund: PendingBedRefund,
        ): Unit = error("Unexpected debit")

        override fun committed(refund: PendingBedRefund): Unit = error("Unexpected debit retirement")
    }

    private fun compositePlace(player: Player): BlockMultiPlaceEvent {
        val foot = blockProxy(Block::class.java) { if (it == "getType") Material.STONE else error(it) }
        val head = blockProxy(Block::class.java) { if (it == "getType") Material.STONE else error(it) }
        val replaced =
            listOf(foot, head).map { block ->
                blockProxy(BlockState::class.java) { method -> if (method == "getBlock") block else error(method) }
            }
        return BlockMultiPlaceEvent(
            replaced,
            blockProxy(Block::class.java),
            object : ItemStack() {},
            player,
            true,
            EquipmentSlot.HAND,
        )
    }

    private fun ordinaryStone(): Block {
        val worldId = UUID.randomUUID()
        val world =
            blockProxy(World::class.java) { method ->
                when (method) {
                    "getName" -> "restricted"
                    "getUID" -> worldId
                    else -> error(method)
                }
            }
        return blockProxy(Block::class.java) { method ->
            when (method) {
                "getWorld" -> world
                "getX", "getY", "getZ" -> 0
                "getType" -> Material.STONE
                else -> error(method)
            }
        }
    }

    private fun <T> assertVetoSurvivesReopening(
        listener: Listener,
        event: T,
        initiallyCancelled: Boolean = false,
    ) where T : Event, T : Cancellable {
        val reopener = ReopenBlockAction()
        event.isCancelled = initiallyCancelled
        TestProfileEvents().use { events ->
            events.register(listener)
            events.register(reopener)
            events.dispatch(event)
        }

        assertTrue(reopener.sawCancellation)
        assertTrue(event.isCancelled)
    }

    private fun player(
        mode: GameMode,
        held: ItemStack? = null,
    ): Player {
        val world = blockProxy(World::class.java) { method -> if (method == "getName") "restricted" else error(method) }
        val inventory =
            blockProxy(PlayerInventory::class.java) { method ->
                if (method == "getItem") held else error(method)
            }
        val id = UUID.randomUUID()
        return blockProxy(Player::class.java) {
            when (it) {
                "getUniqueId" -> id
                "getGameMode" -> mode
                "getWorld" -> world
                "getInventory" -> inventory
                else -> error(it)
            }
        }
    }

    private fun fixtureStack(material: Material): ItemStack =
        object : ItemStack() {
            override fun getType(): Material = material

            override fun isEmpty(): Boolean = false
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
}

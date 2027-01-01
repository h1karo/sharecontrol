// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks

import com.google.inject.Inject
import org.bukkit.event.Listener
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarks
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatches
import ru.h1karo.sharecontrol.core.blocks.marks.edit.InspectBlockMark
import ru.h1karo.sharecontrol.messages.MessageService
import ru.h1karo.sharecontrol.paper.access.PaperAccess
import ru.h1karo.sharecontrol.paper.blocks.beds.BedOriginReader
import ru.h1karo.sharecontrol.paper.blocks.beds.BedUseGuard
import ru.h1karo.sharecontrol.paper.blocks.beds.refunds.processing.BedRefundListener
import ru.h1karo.sharecontrol.paper.blocks.beds.refunds.processing.BedRefundQueue
import ru.h1karo.sharecontrol.paper.blocks.changes.BlockChangeListener
import ru.h1karo.sharecontrol.paper.blocks.changes.events.BlockEventMessages
import ru.h1karo.sharecontrol.paper.blocks.changes.recovery.BlockMarkCleanup
import ru.h1karo.sharecontrol.paper.blocks.changes.recovery.RestoreBlockStates
import ru.h1karo.sharecontrol.paper.blocks.changes.reservations.PendingBlockChanges
import ru.h1karo.sharecontrol.paper.blocks.effects.BlockEffectOriginReader
import ru.h1karo.sharecontrol.paper.blocks.effects.BlockTransformationGuard
import ru.h1karo.sharecontrol.paper.blocks.effects.ExplosionListener
import ru.h1karo.sharecontrol.paper.blocks.mining.BedBlockMining
import ru.h1karo.sharecontrol.paper.blocks.mining.BedMarkCleanup
import ru.h1karo.sharecontrol.paper.blocks.mining.BlockMiningListener
import ru.h1karo.sharecontrol.paper.blocks.movement.PistonListener
import ru.h1karo.sharecontrol.paper.blocks.movement.PistonMovement
import ru.h1karo.sharecontrol.paper.blocks.movement.journal.MovementJournal
import ru.h1karo.sharecontrol.paper.blocks.placement.BlockPlacementListener
import ru.h1karo.sharecontrol.paper.blocks.placement.MultipartBlockPlacement
import ru.h1karo.sharecontrol.paper.blocks.placement.SingleBlockPlacement
import ru.h1karo.sharecontrol.paper.blocks.placement.items.PlacementItemUses
import ru.h1karo.sharecontrol.paper.config.PluginSettings
import ru.h1karo.sharecontrol.paper.event.profiles.access.ProfileActionGuard
import ru.h1karo.sharecontrol.paper.event.profiles.access.ProfileInventoryUses
import java.util.logging.Logger

internal class BlockListeners
    @Inject
    @Suppress("LongParameterList")
    constructor(
        private val settings: PluginSettings,
        private val access: PaperAccess,
        private val marks: BlockMarks,
        private val inspect: InspectBlockMark,
        private val batches: BlockMarkBatches,
        private val journal: MovementJournal,
        private val pending: PendingBlockChanges,
        private val messages: MessageService,
        private val actions: ProfileActionGuard,
        private val inventoryUses: ProfileInventoryUses,
    ) {
        fun assemble(
            logger: Logger,
            refunds: BedRefundQueue,
            itemUses: PlacementItemUses,
            cleanup: BedMarkCleanup,
        ): List<Listener> {
            val eventMessages = BlockEventMessages(logger, messages)
            val markCleanup = BlockMarkCleanup(logger, marks, pending)
            val restore = RestoreBlockStates(logger)
            val beds = BedOriginReader(batches, pending)
            val origins = BlockEffectOriginReader(inspect, pending, beds)
            val movement = PistonMovement(batches, pending, journal, settings, logger)

            return listOf(
                cleanup,
                placement(logger, itemUses, eventMessages, markCleanup, restore),
                BlockChangeListener(itemUses, pending),
                BedRefundListener(refunds),
                mining(beds, cleanup, eventMessages, markCleanup, restore),
                BedUseGuard(beds),
                PistonListener(pending, movement, origins),
                ExplosionListener(origins),
                journal,
                BlockTransformationGuard(inspect, pending),
            )
        }

        private fun placement(
            logger: Logger,
            itemUses: PlacementItemUses,
            eventMessages: BlockEventMessages,
            markCleanup: BlockMarkCleanup,
            restore: RestoreBlockStates,
        ): BlockPlacementListener {
            val single = SingleBlockPlacement(logger, marks, inspect, pending, markCleanup)
            val multipart = MultipartBlockPlacement(batches, pending, restore, itemUses, eventMessages, logger)
            return BlockPlacementListener(
                settings,
                access,
                pending,
                single,
                multipart,
                eventMessages,
                actions,
                itemUses,
                logger,
            )
        }

        private fun mining(
            beds: BedOriginReader,
            cleanup: BedMarkCleanup,
            eventMessages: BlockEventMessages,
            markCleanup: BlockMarkCleanup,
            restore: RestoreBlockStates,
        ): BlockMiningListener =
            BlockMiningListener(
                settings,
                access,
                inspect,
                pending,
                beds,
                BedBlockMining(pending, restore, cleanup),
                markCleanup,
                eventMessages,
                actions,
                inventoryUses,
            )
    }

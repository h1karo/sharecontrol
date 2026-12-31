// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks.beds.refunds.processing

import org.bukkit.NamespacedKey
import org.bukkit.entity.Player
import org.bukkit.plugin.java.JavaPlugin
import ru.h1karo.sharecontrol.core.context.PlayerMode
import ru.h1karo.sharecontrol.core.profiles.ProfileAccess
import ru.h1karo.sharecontrol.paper.blocks.beds.refunds.PendingBedRefund
import ru.h1karo.sharecontrol.paper.blocks.beds.refunds.SaveBedRefund
import ru.h1karo.sharecontrol.paper.blocks.beds.refunds.processing.BedRefundDelivery.Result
import ru.h1karo.sharecontrol.paper.blocks.beds.refunds.storage.BedRefundEvidence
import ru.h1karo.sharecontrol.paper.blocks.beds.refunds.storage.BedRefundEvidence.Debit
import ru.h1karo.sharecontrol.paper.blocks.beds.refunds.storage.BedRefundLog
import ru.h1karo.sharecontrol.paper.blocks.beds.refunds.storage.BedRefundSaves
import ru.h1karo.sharecontrol.paper.blocks.beds.refunds.storage.BedRefundSaves.Reads
import ru.h1karo.sharecontrol.paper.blocks.beds.refunds.storage.BedRefundStore
import ru.h1karo.sharecontrol.paper.blocks.beds.refunds.storage.BedRefundStore.Credit
import ru.h1karo.sharecontrol.paper.context.playerMode
import ru.h1karo.sharecontrol.paper.event.profiles.access.ProfileActionGuard
import ru.h1karo.sharecontrol.paper.storage.profiles.PlayerFiles
import ru.h1karo.sharecontrol.paper.storage.profiles.PlayerStorageDiagnostics
import java.util.UUID
import java.util.logging.Level

/** Owns bed refunds on the server thread independently of the block reservation. */
internal class BedRefundQueue private constructor(
    private val log: BedRefundLog,
    private val recipients: Recipients,
    private val store: BedRefundStore,
    private val saves: BedRefundSaves,
    private val evidence: BedRefundEvidence,
    private val delivery: BedRefundDelivery,
) : SaveBedRefund {
    // An offline rollback may follow the quit save. Never rewrite a disconnected player.
    private val external = mutableMapOf<UUID, PendingBedRefund>()
    private val pending = mutableMapOf<UUID, PendingBedRefund>()
    private val delivering = mutableSetOf<UUID>()
    private val checkpointRetries = mutableSetOf<UUID>()
    private val reported = mutableSetOf<UUID>()
    private val suspended = mutableSetOf<UUID>()
    private var closed = false

    private fun verifySavedDebits(reads: Reads) {
        val unverified = mutableListOf<PendingBedRefund>()
        for (refund in external.values) {
            val debit = evidence.inspectSavedDebit(reads, refund)
            if (debit == Debit.UNVERIFIED) {
                unverified += refund
            }
        }

        unverified.forEach { defer(it) }
    }

    @Suppress("TooGenericExceptionCaught")
    @Throws(SaveBedRefund.DebitFailure::class)
    override fun record(
        player: Player,
        refund: PendingBedRefund,
    ) {
        try {
            evidence.recordDebit(player, refund)
        } catch (failure: RuntimeException) {
            val message = "Cannot record bed debit ${refund.id} for ${refund.playerId}. Check placement."
            log.report(Level.SEVERE, message, failure)
            throw SaveBedRefund.DebitFailure(failure)
        }
    }

    override fun committed(refund: PendingBedRefund) {
        val player = recipients.find(refund.playerId)
        if (player != null && player.isConnected) {
            evidence.clear(player, refund.id)
        } else {
            store.recordPlacementIfAbsent(refund)
        }
    }

    @Throws(SaveBedRefund.Conflict::class)
    override fun enqueue(refund: PendingBedRefund) {
        val existing = pending[refund.id]
        if (existing == null) {
            saves.withDeferredDiagnostics { reads -> publish(reads, refund) }
        } else if (existing != refund) {
            throw SaveBedRefund.Conflict()
        }
    }

    private fun publish(
        reads: Reads,
        refund: PendingBedRefund,
    ) {
        val player = recipients.find(refund.playerId)
        val online = player != null && player.isConnected
        val debit = if (online) evidence.checkpoint(reads, player, refund) else Debit.UNVERIFIED
        if (debit == Debit.UNVERIFIED) {
            store.write(refund)
            external[refund.id] = refund
            if (online) {
                checkpointRetries.add(refund.id)
                defer(refund)
            } else {
                val saved = evidence.inspectSavedDebit(reads, refund)
                if (saved == Debit.UNVERIFIED) {
                    defer(refund)
                }
            }
        }

        pending[refund.id] = refund
        if (refund.mode == null) {
            val message = "Bed refund ${refund.id} for ${refund.playerId} requires manual recovery."
            log.report(Level.WARNING, message)
        } else if (refund.id !in external) {
            deliver(reads, refund)
        }
    }

    fun close() {
        closed = true
    }

    fun recover(player: Player) {
        saves.withDeferredDiagnostics { reads ->
            evidence.reconcilePlacements(player, store)
            for (refund in evidence.readPendingRollbacks(player)) {
                pending.putIfAbsent(refund.id, refund)
            }

            for (refund in pending.values.filter { it.playerId == player.uniqueId }) {
                checkpointRetries.remove(refund.id)
                suspended.remove(refund.id)
                reported.remove(refund.id)

                // Check once even if the player cannot receive items or has no storage space.
                if (refund.mode == null) {
                    defer(refund)
                    continue
                }

                val debit = evidence.inspectDebit(reads, player, refund, refund.id in external)
                when (debit) {
                    Debit.UNVERIFIED -> defer(refund)
                    Debit.VERIFIED -> deliver(reads, refund)
                }
            }
        }
    }

    fun retry() {
        saves.withDeferredDiagnostics { reads ->
            for (refund in pending.values.toList()) {
                deliver(reads, refund)
            }
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private fun deliver(
        reads: Reads,
        refund: PendingBedRefund,
    ) {
        if (refund.id in suspended || refund.id in delivering) {
            return
        }

        delivering.add(refund.id)
        try {
            Attempt(reads, refund).run()
        } catch (conflict: SaveBedRefund.Conflict) {
            val cause = conflict.cause
            if (cause is Exception) {
                reads.recordFailure(refund.playerId, cause, operation = "read bed rollback " + refund.id)
            }

            defer(refund)
        } catch (failure: RuntimeException) {
            reads.recordFailure(refund.playerId, failure, operation = "settle bed refund " + refund.id)
            defer(refund)
        } finally {
            delivering.remove(refund.id)
        }
    }

    private inner class Attempt(
        private val reads: Reads,
        private val refund: PendingBedRefund,
    ) {
        fun run() {
            val mode = refund.mode?.takeUnless { closed }
            val player = recipients.findReady(refund.playerId, mode) ?: return
            val retryCheckpoint = checkpointRetries.remove(refund.id)
            if (retryCheckpoint) {
                val debit = evidence.checkpoint(reads, player, refund)
                if (debit == Debit.UNVERIFIED) {
                    defer(refund)
                    return
                }
            }

            val offline = refund.id in external
            val permission = store.inspectCredit(refund, offline)
            val result =
                when (permission) {
                    Credit.CONFLICT -> Result.DEFERRED
                    Credit.ALLOWED -> delivery.attempt(reads, refund, player, offline)
                }

            when (result) {
                Result.CONFIRMED -> retire(player, offline)
                Result.DEFERRED -> defer(refund)
                Result.FULL -> Unit
            }
        }

        private fun retire(
            player: Player,
            offline: Boolean,
        ) {
            if (offline) {
                store.remove(refund)
                external.remove(refund.id)
            }

            pending.remove(refund.id)
            reported.remove(refund.id)
            delivery.complete(refund.id, player)
        }
    }

    private fun defer(refund: PendingBedRefund) {
        val first = reported.add(refund.id)
        if (first) {
            val message = "Unverified bed refund ${refund.id} for ${refund.playerId}. Check world and player saves."
            log.report(Level.WARNING, message)
        } else {
            // Permit one retry for a transient save error, then wait for the next login.
            suspended.add(refund.id)
        }
    }

    private class Recipients(
        private val profiles: ProfileAccess,
        private val actions: ProfileActionGuard,
        private val findPlayer: (UUID) -> Player?,
    ) {
        fun find(id: UUID): Player? = findPlayer(id)

        fun findReady(
            id: UUID,
            requested: PlayerMode?,
        ): Player? {
            val mode = requested ?: return null
            val state = profiles.state(id)
            val ready = state.readyFor(mode)
            return find(id)?.takeIf { player ->
                val connectedProfile = player.isConnected && !player.isDead && player.gameMode.playerMode() == mode
                ready && connectedProfile && !actions.blocks(player)
            }
        }
    }

    companion object {
        /** Load the primary world's rollback records and check their player saves before attaching listeners. */
        fun load(
            plugin: JavaPlugin,
            profiles: ProfileAccess,
            actions: ProfileActionGuard,
            findPlayer: (UUID) -> Player?,
        ): BedRefundQueue {
            val primary = requireNotNull(plugin.server.getWorld(NamespacedKey.minecraft("overworld")))
            val log = BedRefundLog(plugin.logger)
            val store = BedRefundStore(primary.persistentDataContainer, log)
            val files = PlayerFiles { plugin.server.levelDirectory }
            val diagnostics = PlayerStorageDiagnostics { plugin.logger }
            val saves = BedRefundSaves(files, diagnostics)
            val evidence = BedRefundEvidence(plugin, saves, log)
            val delivery = BedRefundDelivery(plugin, evidence, log)
            val recipients = Recipients(profiles, actions, findPlayer)
            val queue = BedRefundQueue(log, recipients, store, saves, evidence, delivery)
            store.load().associateByTo(queue.external, PendingBedRefund::id)
            queue.pending.putAll(queue.external)
            saves.withDeferredDiagnostics(queue::verifySavedDebits)
            return queue
        }
    }
}

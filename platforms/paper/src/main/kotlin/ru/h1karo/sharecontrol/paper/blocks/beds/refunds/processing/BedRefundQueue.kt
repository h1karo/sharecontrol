// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks.beds.refunds.processing

import org.bukkit.NamespacedKey
import org.bukkit.entity.Player
import org.bukkit.persistence.PersistentDataContainer
import org.bukkit.plugin.java.JavaPlugin
import ru.h1karo.sharecontrol.core.context.PlayerMode
import ru.h1karo.sharecontrol.core.profiles.ProfileAccess
import ru.h1karo.sharecontrol.paper.blocks.beds.refunds.PendingBedRefund
import ru.h1karo.sharecontrol.paper.blocks.beds.refunds.SaveBedRefund
import ru.h1karo.sharecontrol.paper.blocks.beds.refunds.processing.BedRefundDelivery.Result
import ru.h1karo.sharecontrol.paper.blocks.beds.refunds.storage.BedRefundEvidence
import ru.h1karo.sharecontrol.paper.blocks.beds.refunds.storage.BedRefundEvidence.Debit
import ru.h1karo.sharecontrol.paper.blocks.beds.refunds.storage.BedRefundLog
import ru.h1karo.sharecontrol.paper.blocks.beds.refunds.storage.BedRefundPlayerKeys
import ru.h1karo.sharecontrol.paper.blocks.beds.refunds.storage.BedRefundSaves
import ru.h1karo.sharecontrol.paper.blocks.beds.refunds.storage.BedRefundSaves.Reads
import ru.h1karo.sharecontrol.paper.blocks.beds.refunds.storage.BedRefundStore
import ru.h1karo.sharecontrol.paper.blocks.beds.refunds.storage.BedRefundStore.Credit
import ru.h1karo.sharecontrol.paper.context.playerMode
import ru.h1karo.sharecontrol.paper.diagnostics.PlayerStorageDiagnostics
import ru.h1karo.sharecontrol.paper.event.profiles.access.ProfileActionGuard
import ru.h1karo.sharecontrol.paper.storage.saves.PlayerFiles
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
    private val pending = mutableMapOf<UUID, Debt>()
    private val activeRecipients = mutableSetOf<UUID>()
    private var closed = false

    private class Debt(
        val refund: PendingBedRefund,
        var publication: Publication,
    ) {
        enum class Publication { PUBLISHING, PLAYER_DUE, WORLD_ROLLBACK, ALREADY_PAID }

        enum class RetryPhase { READY, RETRY, SUSPENDED }

        val credit = BedRefundDelivery.State()
        var retryPhase = RetryPhase.READY
        var retryCheckpoint = false
        var confirmed: Result.Confirmed? = null
        val external: Boolean get() = publication == Publication.WORLD_ROLLBACK

        /** A failed publication may have left both a due marker and a world record. */
        fun reconcilePublication(store: BedRefundStore) {
            if (confirmed != null || publication == Publication.PUBLISHING) {
                return
            }

            val world = external || store.hasRollback(refund.id)
            if (store.inspectCredit(refund, world) == Credit.CONFLICT) {
                throw SaveBedRefund.Conflict()
            }

            if (world) {
                publication = Publication.WORLD_ROLLBACK
            }
        }

        @Suppress("TooGenericExceptionCaught")
        fun checkpoint(
            evidence: BedRefundEvidence,
            reads: Reads,
            player: Player,
            worldConfirmed: Boolean,
            finalSettlement: Boolean,
        ): Debit =
            try {
                evidence.checkpoint(reads, player, refund)
            } catch (failure: RuntimeException) {
                if (!worldConfirmed && !finalSettlement) {
                    throw failure
                }

                val action = if (finalSettlement) "checkpoint final bed rollback" else "checkpoint bed rollback"
                reads.recordFailure(refund.playerId, failure, operation = "$action ${refund.id}")
                Debit.UNVERIFIED
            }

        fun canAttempt(login: Boolean): Boolean =
            when (publication) {
                Publication.PUBLISHING, Publication.ALREADY_PAID -> false
                Publication.PLAYER_DUE, Publication.WORLD_ROLLBACK -> login || retryPhase != RetryPhase.SUSPENDED
            }
    }

    private fun verifySavedDebits(reads: Reads) {
        for (debt in pending.values.toList()) {
            val saved = reads.readAndCollectFailure(debt.refund.playerId)
            val debit = evidence.inspectSavedDebit(saved, debt.refund)
            if (debit == Debit.UNVERIFIED) {
                defer(debt)
            }
        }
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

    @Suppress("TooGenericExceptionCaught")
    override fun committed(refund: PendingBedRefund) {
        try {
            val player = recipients.find(refund.playerId)
            if (player != null && player.isConnected) {
                evidence.clear(player, refund)
            } else {
                store.recordPlacementIfAbsent(refund)
            }
        } catch (failure: RuntimeException) {
            log.report(Level.WARNING, "Check committed bed ${refund.id} for ${refund.playerId}.", failure)
        }
    }

    @Suppress("TooGenericExceptionCaught")
    @Throws(SaveBedRefund.Conflict::class, SaveBedRefund.PublicationFailure::class)
    override fun enqueue(refund: PendingBedRefund) {
        saves.withDeferredDiagnostics { reads ->
            try {
                accept(reads, refund)
            } catch (failure: RuntimeException) {
                val action = if (closed) "publish final bed rollback" else "publish bed rollback"
                reads.recordFailure(refund.playerId, failure, operation = "$action ${refund.id}")
                when (failure) {
                    is SaveBedRefund.Conflict, is SaveBedRefund.PublicationFailure -> throw failure
                    else -> throw SaveBedRefund.PublicationFailure(failure)
                }
            }
        }
    }

    private fun accept(
        reads: Reads,
        refund: PendingBedRefund,
    ) {
        val debt = Debt(refund, Debt.Publication.PUBLISHING)
        val existing = pending.putIfAbsent(refund.id, debt)
        if (existing != null) {
            if (existing.refund != refund || existing.publication == Debt.Publication.PUBLISHING) {
                throw SaveBedRefund.Conflict()
            }

            existing.reconcilePublication(store)
            return
        }

        try {
            publish(reads, debt)
        } finally {
            if (debt.publication == Debt.Publication.PUBLISHING) {
                pending.remove(refund.id)
            }
        }

        if (refund.mode == null) {
            log.report(Level.WARNING, "Bed refund ${refund.id} for ${refund.playerId} requires manual recovery.")
        } else if (debt.publication == Debt.Publication.PLAYER_DUE) {
            deliver(reads, debt)
        }
    }

    private fun publish(
        reads: Reads,
        debt: Debt,
    ) {
        val refund = debt.refund
        val player = recipients.find(refund.playerId)
        val world = store.hasRollback(refund.id)
        if (world) {
            store.write(refund)
        }

        if (player != null && player.isConnected) {
            // Keep the ID in flight through saveData, even when the world already owns the rollback.
            val debit = debt.checkpoint(evidence, reads, player, worldConfirmed = world, finalSettlement = closed)
            if (debit == Debit.VERIFIED) {
                debt.publication = if (world) Debt.Publication.WORLD_ROLLBACK else Debt.Publication.PLAYER_DUE
                return
            }

            debt.retryCheckpoint = true
        }

        val saved = reads.readAndCollectFailure(refund.playerId)
        if (!world && delivery.alreadyPaid(saved, refund)) {
            debt.publication = Debt.Publication.ALREADY_PAID
            pending.remove(refund.id)
        } else {
            if (!world) {
                store.write(refund)
            }

            debt.publication = Debt.Publication.WORLD_ROLLBACK
            if (debt.retryCheckpoint || evidence.inspectSavedDebit(saved, refund) == Debit.UNVERIFIED) {
                defer(debt)
            }
        }
    }

    fun close() {
        closed = true
    }

    fun recover(player: Player) {
        if (player.uniqueId in activeRecipients) {
            return
        }

        saves.withDeferredDiagnostics { reads ->
            evidence.reconcilePlacements(player, store)
            val clearing = pending.values.filter { it.confirmed != null }.map { it.refund.id }
            for (refund in evidence.readPendingRollbacks(player, clearing)) {
                pending.putIfAbsent(refund.id, Debt(refund, Debt.Publication.PLAYER_DUE))
            }

            for (debt in pending.values.toList()) {
                if (debt.refund.playerId == player.uniqueId) {
                    deliver(reads, debt, player)
                }
            }
        }
    }

    fun retry() {
        saves.withDeferredDiagnostics { reads ->
            for (debt in pending.values.toList()) {
                deliver(reads, debt)
            }
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private fun deliver(
        reads: Reads,
        debt: Debt,
        joining: Player? = null,
    ) {
        val refund = debt.refund
        if (closed || pending[refund.id] !== debt || !debt.canAttempt(joining != null)) {
            return
        }

        val acquired = activeRecipients.add(refund.playerId)
        if (!acquired) {
            return
        }

        try {
            val attempt = Attempt(reads, debt)
            if (joining == null) {
                attempt.run()
            } else {
                attempt.resume(joining)
            }
        } catch (failure: RuntimeException) {
            reads.recordFailure(refund.playerId, failure, operation = "settle bed refund " + refund.id)
            defer(debt)
        } finally {
            activeRecipients.remove(refund.playerId)
        }
    }

    private inner class Attempt(
        private val reads: Reads,
        private val debt: Debt,
    ) {
        private val refund = debt.refund

        fun resume(player: Player) {
            debt.retryPhase = Debt.RetryPhase.READY
            debt.retryCheckpoint = false
            debt.reconcilePublication(store)
            if (debt.confirmed != null) {
                run()
                return
            }

            val debit = evidence.findVerifiedDebit(reads, player, refund, debt.external)
            val ready = refund.mode != null && debit != null
            if (ready) {
                run()
            } else {
                defer(debt)
            }
        }

        fun run() {
            val player = recipients.findReady(refund.playerId, refund.mode) ?: return
            val confirmed = debt.confirmed
            if (confirmed != null) {
                retire(player, confirmed)
            } else {
                credit(player)
            }
        }

        private fun credit(player: Player) {
            // Each recheck consumes one checkpoint or rollback. The next pass reads all evidence anew.
            do {
                val result = advance(player)
                when (result) {
                    is Result.Confirmed -> retire(player, result)
                    Result.Deferred -> defer(debt)
                    Result.Full, Result.Recheck -> Unit
                }
            } while (result == Result.Recheck && stillReady(player))
        }

        private fun stillReady(player: Player): Boolean {
            if (closed) {
                return false
            }

            return recipients.findReady(refund.playerId, refund.mode) === player
        }

        private fun advance(player: Player): Result {
            if (debt.retryCheckpoint) {
                val debit = evidence.checkpoint(reads, player, refund)
                debt.retryCheckpoint = debit == Debit.UNVERIFIED
                return if (debt.retryCheckpoint) Result.Deferred else Result.Recheck
            }

            val permission = store.inspectCredit(refund, debt.external)
            return when (permission) {
                Credit.CONFLICT -> Result.Deferred
                Credit.ALLOWED -> delivery.attempt(reads, refund, player, debt.external, debt.credit)
            }
        }

        private fun retire(
            player: Player,
            confirmed: Result.Confirmed,
        ) {
            debt.confirmed = confirmed
            if (debt.external && store.hasRollback(refund.id)) {
                store.remove(refund)
            }

            delivery.complete(refund, player, confirmed)
            pending.remove(refund.id)
        }
    }

    private fun defer(debt: Debt) {
        val refund = debt.refund
        if (debt.retryPhase == Debt.RetryPhase.READY) {
            debt.retryPhase = Debt.RetryPhase.RETRY
            val identity = "${refund.id} for ${refund.playerId}"
            val message =
                if (debt.confirmed == null) {
                    "Unverified bed refund $identity. Check world and player saves."
                } else {
                    "Bed refund $identity was credited. Check remaining evidence before cleanup."
                }
            log.report(Level.WARNING, message)
        } else {
            debt.retryPhase = Debt.RetryPhase.SUSPENDED
        }
    }

    class Recipients(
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
            files: PlayerFiles,
            findPlayer: (UUID) -> Player?,
        ): BedRefundQueue {
            val primary = requireNotNull(plugin.server.getWorld(NamespacedKey.minecraft("overworld")))
            val recipients = Recipients(profiles, actions, findPlayer)
            return load(plugin, recipients, files, primary.persistentDataContainer)
        }

        fun load(
            plugin: JavaPlugin,
            recipients: Recipients,
            files: PlayerFiles,
            worldData: PersistentDataContainer,
        ): BedRefundQueue {
            val log = BedRefundLog(plugin.logger)
            val store = BedRefundStore(worldData, log)
            val diagnostics = PlayerStorageDiagnostics { plugin.logger }
            val saves = BedRefundSaves(files, diagnostics)
            val keys = BedRefundPlayerKeys(plugin)
            val evidence = BedRefundEvidence(keys, saves, log)
            val delivery = BedRefundDelivery(keys, evidence, log)
            val queue = BedRefundQueue(log, recipients, store, saves, evidence, delivery)
            for (refund in store.load()) {
                queue.pending[refund.id] = Debt(refund, Debt.Publication.WORLD_ROLLBACK)
            }

            saves.withDeferredDiagnostics(queue::verifySavedDebits)
            return queue
        }
    }
}

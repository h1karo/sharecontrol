// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks.changes.reservations

import org.bukkit.World
import org.bukkit.block.Block
import org.bukkit.plugin.Plugin
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.lang.reflect.Proxy
import java.util.UUID
import java.util.logging.Level
import java.util.logging.Logger

internal class ChunkTicketTest {
    private val acquireFailure = IllegalStateException("ticket acquisition")
    private val releaseFailure = IllegalStateException("ticket release")
    private val reports = mutableListOf<Throwable?>()
    private val logger =
        object : Logger(null, null) {
            override fun log(
                level: Level,
                msg: String,
                thrown: Throwable?,
            ) {
                reports += thrown
            }
        }
    private val plugin =
        proxy(Plugin::class.java) { method, _ ->
            check(method == "getLogger")
            logger
        }
    private val pending = PendingBlockChanges(plugin, PendingBlockLookup { false })
    private val firstChunk = -2 to 1
    private val secondChunk = -1 to 1
    private val tickets = mutableSetOf<Pair<Int, Int>>()
    private val releases = mutableListOf<Pair<Int, Int>>()
    private var insertBeforeFailure = false
    private var failInspection = false
    private var failedReleaseChunk: Pair<Int, Int>? = null
    private val world =
        proxy(World::class.java) { method, args ->
            when (method) {
                "getUID" -> {
                    UUID(0, 1)
                }

                "hashCode" -> {
                    1
                }

                "getPluginChunkTickets" -> {
                    val chunk = (args[0] as Int) to (args[1] as Int)
                    if (failInspection && chunk in tickets && chunk == secondChunk) {
                        error("ticket inspection")
                    }

                    if (chunk in tickets) listOf(plugin) else emptyList<Plugin>()
                }

                "addPluginChunkTicket", "removePluginChunkTicket" -> {
                    assertSame(plugin, args[2])
                    val chunk = (args[0] as Int) to (args[1] as Int)
                    if (method == "addPluginChunkTicket") acquire(chunk) else release(chunk)
                }

                else -> {
                    error(method)
                }
            }
        }
    private val first = block(-17)
    private val second = block(-16)

    @Test
    fun secondChunkFailureReleasesOnlyTheNewTicketEvenWithoutAnotherChange() {
        val failure = failedReservation()
        assertSame(acquireFailure, failure.cause)
        assertTrue(tickets.isEmpty())
        assertFalse(pending.contains(first))
        assertFalse(pending.contains(second))
        pending.close()
        assertEquals(listOf(firstChunk), releases)
    }

    @Test
    fun failedLoadAfterInsertionRollsBackBothTicketsEvenWhenInspectionFails() {
        insertBeforeFailure = true
        val failure = failedReservation()
        assertSame(acquireFailure, failure.cause)
        assertTrue(tickets.isEmpty())
        assertEquals(listOf(firstChunk, secondChunk), releases)
        releases.clear()
        failInspection = true
        failedReleaseChunk = secondChunk
        val rejected = failedReservation()
        assertSame(acquireFailure, rejected.cause)
        assertTrue(acquireFailure.suppressed.isEmpty())
        assertEquals("ticket inspection", rejected.suppressed.first().message)
        assertSame(releaseFailure, rejected.suppressed[1])
        assertEquals(2, rejected.suppressed.size)
        assertEquals(setOf(secondChunk), tickets)
        failedReleaseChunk = null
        pending.settle()
        assertTrue(tickets.isEmpty())
        assertEquals(listOf(firstChunk, secondChunk, secondChunk), releases)
    }

    @Test
    fun anExistingReservationKeepsItsTicketUntilItsOwnCompletion() {
        var complete = false
        val shared = block(-18)
        pending.reserve(listOf(shared)) { complete }
        failedReservation()
        pending.settle()
        assertTrue(pending.contains(shared))
        assertTrue(releases.isEmpty())
        assertEquals(setOf(firstChunk), tickets)
        complete = true
        pending.settle()
        assertEquals(listOf(firstChunk), releases)
        assertTrue(tickets.isEmpty())
    }

    @Test
    fun aTicketAlreadyHeldByAnotherCallerIsNeverReleased() {
        tickets += firstChunk
        failedReservation()
        pending.reserve(listOf(first)) { true }
        pending.close()
        assertTrue(releases.isEmpty())
        assertEquals(setOf(firstChunk), tickets)
    }

    @Test
    fun failedReleaseKeepsTheOriginalFailureAndRetriesWithoutAnyPendingPositions() {
        failedReleaseChunk = firstChunk
        val failure = failedReservation()
        assertSame(acquireFailure, failure.cause)
        assertSame(releaseFailure, failure.suppressed.single())
        assertFalse(pending.contains(first))
        assertEquals(setOf(firstChunk), tickets)
        failedReleaseChunk = null
        pending.settle()
        assertTrue(tickets.isEmpty())
        assertEquals(listOf(firstChunk, firstChunk), releases)
    }

    @Test
    fun settlementFailureDoesNotHideTicketCleanupFailureOrSkipOtherChunks() {
        val settlement = IllegalArgumentException("settlement")
        pending.reserve(listOf(first, block(16))) { throw settlement }
        failedReleaseChunk = firstChunk
        val failure = assertThrows<IllegalArgumentException> { pending.close() }
        assertSame(settlement, failure)
        assertSame(releaseFailure, failure.suppressed.single())
        assertEquals(listOf(firstChunk, 1 to 1), releases)
        assertFalse(pending.contains(first))
        failedReleaseChunk = null
        pending.close()
        assertTrue(tickets.isEmpty())
        assertEquals(listOf(firstChunk, 1 to 1, firstChunk), releases)
    }

    @Test
    fun repeatedTickReleaseFailuresKeepOneDiagnosticAndRetryOnlyOutstandingTickets() {
        pending.reserve(listOf(first, block(16))) { true }
        failedReleaseChunk = firstChunk
        repeat(3) { pending.settle() }
        assertSame(releaseFailure, reports.single())
        assertEquals(setOf(firstChunk), tickets)
        assertEquals(1, releases.count { it == (1 to 1) })
        failedReleaseChunk = null
        pending.settle()
        assertTrue(tickets.isEmpty())
    }

    @Test
    fun restorationFallsBackForBothRefusalsAndOnlyReportsProviderFailure() {
        var restores = 0
        pending.reserve(listOf(first)) { true }
        pending.restoreAfterDispatch(listOf(first)) { restores++ }
        assertTrue(reports.isEmpty())
        pending.restoreAfterDispatch(listOf(second)) { restores++ }
        assertSame(acquireFailure, reports.single()?.cause)
        assertEquals(0, restores)
        pending.settle()
        pending.close()
        assertEquals(2, restores)
    }

    private fun failedReservation(): ReservationException.TicketFailure =
        assertThrows<ReservationException.TicketFailure> {
            pending.reserve(listOf(first, second)) { error("Refused work must never run") }
        }

    private fun acquire(chunk: Pair<Int, Int>): Boolean {
        if (chunk == secondChunk) {
            if (insertBeforeFailure) {
                tickets += chunk
            }

            throw acquireFailure
        }

        return tickets.add(chunk)
    }

    private fun release(chunk: Pair<Int, Int>): Boolean {
        releases += chunk
        if (chunk == failedReleaseChunk) {
            throw releaseFailure
        }

        return tickets.remove(chunk)
    }

    private fun block(x: Int): Block =
        proxy(Block::class.java) { method, _ ->
            when (method) {
                "getWorld" -> world
                "getX" -> x
                "getY" -> 20
                "getZ" -> 16
                else -> error(method)
            }
        }

    private fun <T> proxy(
        type: Class<T>,
        read: (String, Array<out Any?>) -> Any,
    ): T =
        type.cast(
            Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { instance, method, args ->
                if (method.name == "equals") instance === args?.first() else read(method.name, args ?: emptyArray())
            },
        )
}

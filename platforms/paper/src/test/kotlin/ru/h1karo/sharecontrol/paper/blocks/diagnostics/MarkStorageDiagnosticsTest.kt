// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks.diagnostics

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarkUnavailableException
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.logging.Level
import java.util.logging.Logger

internal class MarkStorageDiagnosticsTest {
    @Test
    fun repeatedJournalWarningsLeaveTechnicalFailuresVisible() {
        val reports = mutableListOf<Pair<String, Throwable?>>()
        val logger =
            object : Logger(null, null) {
                override fun log(
                    level: Level,
                    msg: String,
                    thrown: Throwable?,
                ) {
                    reports += msg to thrown
                }
            }
        val diagnostics = MarkStorageDiagnostics { 0L }
        val cause = IOException("storage")
        repeat(100) { diagnostics.warnRetry(logger, "Cannot recover movement.") }
        assertEquals(1, reports.size)
        repeat(100) { diagnostics.warnRetry(logger, "Retry $it") }
        assertEquals(64, reports.size)
        diagnostics.warnQuarantine(logger, "Changed journal bytes")
        diagnostics.report(logger, "recover movement", cause)
        assertEquals(66, reports.size)
        assertEquals("Changed journal bytes" to null, reports[64])
        assertSame(cause, reports.last().second)
    }

    @Test
    fun repeatedFailuresDoNotHideOtherPositionsOrAChangedRecoveryOutcome() {
        val records = mutableListOf<Throwable?>()
        val logger =
            object : Logger(null, null) {
                override fun log(
                    level: Level,
                    msg: String,
                    thrown: Throwable?,
                ) {
                    records += thrown
                }
            }
        var now = 0L
        var clockReads = 0
        val diagnostics =
            MarkStorageDiagnostics {
                clockReads++
                now
            }
        assertEquals(0, clockReads)
        val cause = IOException("storage")
        val failure = BlockMarkUnavailableException(cause)
        diagnostics.report(logger, "write at A", failure)
        assertEquals(1, clockReads)
        diagnostics.report(logger, "write at A", failure)
        diagnostics.report(logger, "write at B", failure)
        repeat(100) {
            diagnostics.report(logger, "write at A", failure)
            diagnostics.report(logger, "write at B", failure)
        }
        assertEquals(2, records.size)

        val recovery = IOException("rollback")
        cause.addSuppressed(recovery)
        diagnostics.report(logger, "write at B", failure)
        diagnostics.report(logger, "write at B", failure)
        assertEquals(3, records.size)
        val reported = checkNotNull(records.last()?.cause)
        assertSame(recovery, reported.suppressed.single())

        val other = IllegalStateException("read")
        diagnostics.report(logger, "write at B", other)
        assertSame(other, records.last())

        repeat(100) { diagnostics.report(logger, "write at $it", failure) }
        assertEquals(64, records.size)
        now += TimeUnit.MINUTES.toNanos(1)
        diagnostics.report(logger, "write at A", failure)
        assertEquals(65, records.size)
    }

    @Test
    fun failedLoggingLeavesTheNextAttemptEligibleForReporting() {
        val records = mutableListOf<Throwable?>()
        val outage = IllegalStateException("logger unavailable")
        val diagnostics = MarkStorageDiagnostics()
        val logger =
            object : Logger(null, null) {
                var attempts = 0

                override fun log(
                    level: Level,
                    msg: String,
                    thrown: Throwable?,
                ) {
                    attempts++
                    if (attempts <= 100) {
                        diagnostics.report(this, msg, thrown, level)
                        throw outage
                    }

                    records += thrown
                }
            }
        val cause = IOException("storage")
        repeat(100) { diagnostics.report(logger, "write at A", cause) }
        assertEquals(100, logger.attempts)
        assertSame(outage, cause.suppressed.single())

        diagnostics.report(logger, "write at A", cause)
        diagnostics.report(logger, "write at A", cause)
        assertEquals(101, logger.attempts)
        assertSame(cause, records.single())
    }
}

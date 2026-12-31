// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks.diagnostics

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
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
    fun constructionDoesNotStartTheReportingWindow() {
        var clockRead = false
        val diagnostics =
            MarkStorageDiagnostics {
                clockRead = true
                0L
            }
        assertEquals(false, clockRead)
        diagnostics.report(RecordingLogger(), "read", null)
        assertTrue(clockRead)
    }

    @Test
    fun repeatedFailuresDoNotHideOtherPositionsOrAChangedRecoveryOutcome() {
        val logger = RecordingLogger()
        val diagnostics = MarkStorageDiagnostics { 0L }
        val cause = IOException("storage")
        val failure = BlockMarkUnavailableException(cause)
        repeat(100) {
            diagnostics.report(logger, "write at A", failure)
            diagnostics.report(logger, "write at B", failure)
        }

        assertEquals(2, logger.records.size)
        val recovery = IOException("rollback")
        cause.addSuppressed(recovery)
        repeat(2) { diagnostics.report(logger, "write at B", failure) }
        assertEquals(3, logger.records.size)
        val reported = checkNotNull(logger.records.last()?.cause)
        assertSame(recovery, reported.suppressed.single())

        val other = IllegalStateException("read")
        diagnostics.report(logger, "write at B", other)
        assertSame(other, logger.records.last())
    }

    @Test
    fun aDifferentSecondRecoveryFailureRemainsVisibleEvenWithACyclicCause() {
        val diagnostics = MarkStorageDiagnostics { 0L }
        val logger = RecordingLogger()
        for (detail in listOf("first slot", "second slot", "first slot")) {
            val failure = IOException("write")
            failure.addSuppressed(IOException("rollback", failure))
            failure.addSuppressed(IOException(detail))
            diagnostics.report(logger, "write", failure)
        }

        assertEquals(listOf("first slot", "second slot"), logger.records.map { it?.suppressed?.last()?.message })
    }

    @Test
    fun theSharedFailureBudgetExpiresAfterOneMinute() {
        var now = 0L
        val diagnostics = MarkStorageDiagnostics { now }
        val logger = RecordingLogger()
        val failure = IOException("storage")
        repeat(100) { diagnostics.report(logger, "write at $it", failure) }
        assertEquals(64, logger.records.size)
        now += TimeUnit.MINUTES.toNanos(1)
        diagnostics.report(logger, "write at 0", failure)
        assertEquals(65, logger.records.size)
    }

    private class RecordingLogger : Logger(null, null) {
        val records = mutableListOf<Throwable?>()

        override fun log(
            level: Level,
            msg: String,
            thrown: Throwable?,
        ) {
            records += thrown
        }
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
        assertTrue(cause.suppressed.isEmpty())

        diagnostics.report(logger, "write at A", cause)
        diagnostics.report(logger, "write at A", cause)
        assertEquals(101, logger.attempts)
        assertSame(cause, records.single())
    }
}

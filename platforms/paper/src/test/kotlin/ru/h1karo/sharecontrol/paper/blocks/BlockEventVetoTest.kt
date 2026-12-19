// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks

import org.bukkit.event.Cancellable
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

internal class BlockEventVetoTest {
    @Test
    fun retainsDenialAfterAnotherListenerClearsCancellation() {
        val veto = BlockEventVeto()
        val event: Cancellable = TestEvent()
        var notices = 0
        veto.apply(event, { false }) { notices++ }
        assertTrue(event.isCancelled)

        event.isCancelled = false
        assertFalse(veto.finish(event, { error("The denial already exists") }) { notices++ })
        assertTrue(event.isCancelled)
        assertEquals(1, notices)
    }

    @Test
    fun preservesAnotherListenersCancellationOfAnAllowedAction() {
        val veto = BlockEventVeto()
        val event: Cancellable = TestEvent()
        veto.apply(event) { true }

        event.isCancelled = true
        assertFalse(veto.finish(event) { error("The cancellation must remain") })
        assertTrue(event.isCancelled)
    }

    @Test
    fun finishesAnAllowedActionWithoutRepeatingItsDecision() {
        val veto = BlockEventVeto()
        val event: Cancellable = TestEvent()
        veto.apply(event) { true }

        assertTrue(veto.finish(event) { error("Repeating a decision could queue a second world change") })
        assertFalse(event.isCancelled)
    }

    @Test
    fun evaluatesAReopenedEventThatSkippedTheEarlierHandler() {
        val veto = BlockEventVeto()
        val denied: Cancellable = TestEvent()
        val allowed: Cancellable = TestEvent()
        var notices = 0

        assertFalse(veto.finish(denied, { false }) { notices++ })
        assertTrue(denied.isCancelled)
        assertTrue(veto.finish(allowed, { true }) { notices++ })
        assertFalse(allowed.isCancelled)
        assertEquals(1, notices)
    }

    private class TestEvent : Cancellable {
        private var cancelled = false

        override fun isCancelled(): Boolean = cancelled

        override fun setCancelled(cancel: Boolean) {
            cancelled = cancel
        }
    }
}

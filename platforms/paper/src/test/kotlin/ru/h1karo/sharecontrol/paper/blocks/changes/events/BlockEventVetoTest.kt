// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks.changes.events

import org.bukkit.event.Cancellable
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import ru.h1karo.sharecontrol.paper.worldpolicy.RulesMessages

internal class BlockEventVetoTest {
    @Test
    fun retainsDenialAfterAnotherListenerClearsCancellation() {
        val veto = BlockEventVeto()
        val event: Cancellable = TestEvent()
        var notices = 0
        veto.apply(event, { notices++ }) { throw BlockActionDeniedException(RulesMessages.protectedBreak()) }
        assertTrue(event.isCancelled)

        event.isCancelled = false
        assertFalse(veto.finish(event, { notices++ }) { error("The denial already exists") })
        assertTrue(event.isCancelled)
        assertEquals(1, notices)
    }

    @Test
    fun preservesAnotherListenersCancellationOfAnAllowedAction() {
        val veto = BlockEventVeto()
        val event: Cancellable = TestEvent()
        veto.apply(event) {}

        event.isCancelled = true
        assertFalse(veto.finish(event) { error("The cancellation must remain") })
        assertTrue(event.isCancelled)
    }

    @Test
    fun finishesAnAllowedActionWithoutRepeatingItsDecision() {
        val veto = BlockEventVeto()
        val event: Cancellable = TestEvent()
        veto.apply(event) {}

        assertTrue(veto.finish(event) { error("Repeating a decision could queue a second world change") })
        assertFalse(event.isCancelled)
    }

    @Test
    fun evaluatesAReopenedEventThatSkippedTheEarlierHandler() {
        val veto = BlockEventVeto()
        val denied: Cancellable = TestEvent()
        val allowed: Cancellable = TestEvent()
        var notices = 0

        val result =
            veto.finish(denied, { notices++ }) {
                throw BlockActionDeniedException(RulesMessages.protectedBreak())
            }
        assertFalse(result)
        assertTrue(denied.isCancelled)
        assertTrue(veto.finish(allowed, { notices++ }) {})
        assertFalse(allowed.isCancelled)
        assertEquals(1, notices)
    }

    @Test
    fun keepsTheFirstSilentRefusalWhenAnotherHandlerReopensTheEvent() {
        val veto = BlockEventVeto()
        val event = TestEvent()
        veto.apply(event, { error("Silent denial") }) { throw BlockActionDeniedException() }
        event.isCancelled = false
        veto.apply(event) { error("A refusal must not enqueue work on reentry") }
        assertTrue(event.isCancelled)
        event.isCancelled = false
        assertFalse(veto.finish(event) { error("Denied earlier") })
        assertTrue(event.isCancelled)
    }

    private class TestEvent : Cancellable {
        private var cancelled = false

        override fun isCancelled(): Boolean = cancelled

        override fun setCancelled(cancel: Boolean) {
            cancelled = cancel
        }
    }
}

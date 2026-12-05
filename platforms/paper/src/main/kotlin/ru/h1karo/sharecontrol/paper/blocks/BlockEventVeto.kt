// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks

import org.bukkit.event.Cancellable
import java.util.IdentityHashMap

/** Retains ShareControl's decision for one synchronous Paper event dispatch. */
internal class BlockEventVeto {
    private val decisions = IdentityHashMap<Cancellable, Boolean>()

    fun apply(
        event: Cancellable,
        allows: () -> Boolean,
    ) {
        val allowed = allows()
        decisions[event] = allowed
        if (!allowed) {
            event.isCancelled = true
        }
    }

    fun finish(
        event: Cancellable,
        allows: () -> Boolean,
    ): Boolean {
        val allowed = decisions.remove(event)
        if (event.isCancelled) {
            return false
        }

        // A later HIGHEST listener may reverse a veto or reopen an event skipped at HIGHEST.
        // Paper consumes the cancellation after dispatch, so enforce the policy at MONITOR.
        val finalDecision = allowed ?: allows()
        if (!finalDecision) {
            event.isCancelled = true
        }

        return finalDecision
    }
}

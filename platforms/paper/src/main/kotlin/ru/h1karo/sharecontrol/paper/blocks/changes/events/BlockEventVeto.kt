// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks.changes.events

import org.bukkit.event.Cancellable
import ru.h1karo.sharecontrol.messages.Message
import java.util.IdentityHashMap

/** Retains the first result for one synchronous Paper event dispatch, including silent denials. */
internal class BlockEventVeto {
    private val decisions = IdentityHashMap<Cancellable, Boolean>()

    fun apply(
        event: Cancellable,
        onDenied: (Message) -> Unit = {},
        prepare: () -> Unit,
    ) {
        if (event !in decisions) {
            val refusal = attempt(prepare)
            decisions[event] = refusal == null
            if (refusal != null) {
                cancel(event, refusal, onDenied)
            }
        } else if (decisions[event] == false) {
            event.isCancelled = true
        }
    }

    /** Reapply a veto after reopening. Only prepare an event skipped at HIGHEST. */
    fun finish(
        event: Cancellable,
        onDenied: (Message) -> Unit = {},
        prepare: () -> Unit,
    ): Boolean {
        val allowed = decisions.remove(event)
        if (event.isCancelled) {
            return false
        }

        return when (allowed) {
            true -> {
                true
            }

            false -> {
                event.isCancelled = true
                false
            }

            null -> {
                val refusal = attempt(prepare)
                if (refusal != null) {
                    cancel(event, refusal, onDenied)
                }

                refusal == null
            }
        }
    }

    private fun attempt(prepare: () -> Unit): BlockActionDeniedException? =
        try {
            prepare()
            null
        } catch (refusal: BlockActionDeniedException) {
            refusal
        }

    private fun cancel(
        event: Cancellable,
        refusal: BlockActionDeniedException,
        onDenied: (Message) -> Unit,
    ) {
        event.isCancelled = true
        refusal.notice?.let(onDenied)
    }
}

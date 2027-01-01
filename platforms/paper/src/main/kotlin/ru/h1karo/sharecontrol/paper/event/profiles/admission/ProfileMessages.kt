// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.profiles.admission

import ru.h1karo.sharecontrol.messages.Message
import ru.h1karo.sharecontrol.messages.MessageDomain
import ru.h1karo.sharecontrol.paper.event.profiles.transition.ProfileCoordinator.TransitionOutcome

internal object ProfileMessages {
    private const val DOMAIN = "profiles"

    val domain =
        MessageDomain(
            name = DOMAIN,
            resourceOwner = ProfileMessages::class.java,
            expectedArguments =
                mapOf(
                    "mode-denied" to emptySet(),
                    "temporary-items" to emptySet(),
                    "transition-pending" to emptySet(),
                    "profile-unavailable" to emptySet(),
                    "world-restricted" to emptySet(),
                ),
        )

    fun modeDenied(outcome: TransitionOutcome.Refusal): Message =
        notice(
            when (outcome) {
                TransitionOutcome.Refusal.DENIED -> "mode-denied"
                TransitionOutcome.Refusal.TEMPORARY_ITEMS -> "temporary-items"
                TransitionOutcome.Refusal.PENDING -> "transition-pending"
                TransitionOutcome.Refusal.QUARANTINED -> "profile-unavailable"
            },
        )

    fun unavailable(): Message = notice("profile-unavailable")

    fun worldRestricted(): Message = notice("world-restricted")

    private fun notice(key: String): Message = Message(DOMAIN, key, emptyMap(), Message.Cause.STANDALONE_NOTICE)
}

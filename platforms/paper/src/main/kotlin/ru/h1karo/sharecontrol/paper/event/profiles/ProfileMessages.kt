// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.profiles

import ru.h1karo.sharecontrol.core.profiles.TransitionOutcome
import ru.h1karo.sharecontrol.messages.Message
import ru.h1karo.sharecontrol.messages.MessageCause
import ru.h1karo.sharecontrol.messages.MessageDomain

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

    fun modeDenied(outcome: TransitionOutcome): Message =
        notice(
            when (outcome) {
                TransitionOutcome.DENIED -> "mode-denied"
                TransitionOutcome.TEMPORARY_ITEMS -> "temporary-items"
                TransitionOutcome.PENDING -> "transition-pending"
                TransitionOutcome.QUARANTINED -> "profile-unavailable"
                TransitionOutcome.ALLOWED, TransitionOutcome.STARTED -> error("An admitted change has no denial")
            },
        )

    fun unavailable(): Message = notice("profile-unavailable")

    fun worldRestricted(): Message = notice("world-restricted")

    private fun notice(key: String): Message = Message(DOMAIN, key, emptyMap(), MessageCause.STANDALONE_NOTICE)
}

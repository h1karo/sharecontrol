// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import ru.h1karo.sharecontrol.messages.Message
import ru.h1karo.sharecontrol.paper.worldpolicy.RulesMessages

internal class RulesMessagesTest {
    @Test
    fun unavailableBlockMarkIsARegisteredStandaloneNotice() {
        val message = RulesMessages.markUnavailable()

        assertEquals("rules", message.domain)
        assertEquals("mark-unavailable", message.key)
        assertEquals(Message.Cause.STANDALONE_NOTICE, message.cause)
        assertEquals(emptySet<String>(), RulesMessages.domain.expectedArguments[message.key])
    }
}

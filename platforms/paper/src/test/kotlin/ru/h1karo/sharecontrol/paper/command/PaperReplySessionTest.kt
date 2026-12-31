// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.command

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import ru.h1karo.sharecontrol.messages.Message
import ru.h1karo.sharecontrol.paper.PaperReplySession
import ru.h1karo.sharecontrol.paper.deferredReply

class PaperReplySessionTest {
    @Test
    fun queuedReplyKeepsTheValuesSuppliedBeforeTheCallerReusesItsMap() {
        val arguments = mutableMapOf("version" to "4.0", "file" to "paper.jar")
        val message = Message("updates", "update-available", arguments)
        val replies = mutableListOf<Message>()
        val task = deferredReply(message) { replies += it }

        arguments.clear()
        assertTrue(replies.isEmpty())
        task.run()

        assertEquals(mapOf("version" to "4.0", "file" to "paper.jar"), replies.single().arguments)
    }

    @Test
    fun invalidatedSessionCannotDeliverAfterPluginIsEnabledAgain() {
        val session = PaperReplySession()
        val oldSessionId = session.begin()

        session.invalidate()
        val newSessionId = session.begin()

        assertFalse(session.isCurrent(oldSessionId))
        assertTrue(session.isCurrent(newSessionId))
    }
}

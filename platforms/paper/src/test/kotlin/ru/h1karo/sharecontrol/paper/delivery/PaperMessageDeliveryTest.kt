// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.delivery

import net.kyori.adventure.audience.Audience
import net.kyori.adventure.text.Component
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import ru.h1karo.sharecontrol.messages.MessageChannel
import ru.h1karo.sharecontrol.messages.RenderedMessage
import java.util.logging.LogRecord
import java.util.logging.Logger

internal class PaperMessageDeliveryTest {
    @Test
    fun deliversLiteralTextToTheSelectedAudienceChannelOrNamedLogger() {
        val recipient = RecordingAudience()
        val logger = RecordingLogger()
        val literal = "<red>\u00a7a{player}"

        deliverMessage(RenderedMessage(literal, MessageChannel.CHAT), recipient, logger)
        deliverMessage(RenderedMessage("Action bar", MessageChannel.ACTION_BAR), recipient, logger)
        deliverMessage(RenderedMessage("Log", MessageChannel.LOG), recipient, logger)

        assertEquals(listOf(Component.text(literal)), recipient.chat)
        assertEquals(listOf(Component.text("Action bar")), recipient.actionBar)
        val record = logger.records.single()
        assertEquals("ShareControl", record.loggerName)
        assertEquals("Log", record.message)
    }

    private class RecordingAudience : Audience {
        val chat = mutableListOf<Component>()
        val actionBar = mutableListOf<Component>()

        override fun sendMessage(message: Component) {
            chat += message
        }

        override fun sendActionBar(message: Component) {
            actionBar += message
        }
    }

    private class RecordingLogger : Logger("ShareControl", null) {
        val records = mutableListOf<LogRecord>()

        override fun log(record: LogRecord) {
            records += record
        }
    }
}

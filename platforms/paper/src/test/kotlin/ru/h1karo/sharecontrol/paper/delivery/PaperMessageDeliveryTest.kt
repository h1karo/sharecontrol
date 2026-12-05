// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.delivery

import net.kyori.adventure.audience.Audience
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import ru.h1karo.sharecontrol.messages.MessageChannel
import ru.h1karo.sharecontrol.messages.RenderedMessage
import java.util.logging.LogRecord
import java.util.logging.Logger

internal class PaperMessageDeliveryTest {
    @Test
    fun parsesTemplateColorsWhilePreservingLiteralArgumentsAndLogText() {
        val recipient = RecordingAudience()
        val logger = RecordingLogger()
        val literalArgument = "\\u00A7aB &a"
        val formattedTemplate = "§cA$literalArgument"
        val expectedComponent = Component.text("A$literalArgument", NamedTextColor.RED)

        deliverMessage(RenderedMessage(formattedTemplate, MessageChannel.CHAT), recipient, logger)
        deliverMessage(RenderedMessage(formattedTemplate, MessageChannel.ACTION_BAR), recipient, logger)
        deliverMessage(RenderedMessage("Log §a raw", MessageChannel.LOG), recipient, logger)

        assertEquals(listOf(expectedComponent), recipient.chat)
        assertEquals(listOf(expectedComponent), recipient.actionBar)
        val record = logger.records.single()
        assertEquals("ShareControl", record.loggerName)
        assertEquals("Log §a raw", record.message)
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

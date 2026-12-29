// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.delivery

import net.kyori.adventure.audience.Audience
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import ru.h1karo.sharecontrol.messages.Message
import ru.h1karo.sharecontrol.messages.ResolvedMessage
import java.util.logging.LogRecord
import java.util.logging.Logger

internal class PaperMessageDeliveryTest {
    @Test
    fun parsesTemplateColorsWhilePreservingLiteralArgumentsAndLogText() {
        val recipient = RecordingAudience()
        val logger = RecordingLogger()
        val arguments = mapOf("name" to "&a {other} A§aB", "other" to "Mira")
        val template = "&C&L{name}&r / §9{other} &O{name}&R."
        val literal = "&a {other} A\\u00A7aB"
        val expected = "§c§l$literal§r / §9Mira §o$literal§r."
        for (channel in Message.Channel.entries) {
            val message = Message("test", "styled", arguments, channel = channel)
            deliverMessage(ResolvedMessage(template, message, prefixed = false), recipient, logger)
        }

        val serializer = LegacyComponentSerializer.legacySection()
        assertEquals(expected, serializer.serialize(recipient.chat.single()))
        assertEquals(expected, serializer.serialize(recipient.actionBar.single()))
        val record = logger.records.single()
        assertEquals("ShareControl", record.loggerName)
        assertEquals("&a {other} A§aB / Mira &a {other} A§aB.", record.message)
    }

    @Test
    fun legacySyntaxCannotCrossArgumentBoundaries() {
        val template = "&{name} §{name} §#ff00ff &x &z §"
        val reply = Message("test", "boundary", mapOf("name" to "a"))
        val message = ResolvedMessage(template, reply, prefixed = true)
        val actual = LegacyComponentSerializer.legacySection().serialize(message.component())
        assertEquals("""[ShareControl] &a \u00A7a \u00A7#ff00ff &x &z \u00A7""", actual)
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

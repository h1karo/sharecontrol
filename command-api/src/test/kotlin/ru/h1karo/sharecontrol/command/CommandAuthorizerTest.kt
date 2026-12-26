// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.command

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import ru.h1karo.sharecontrol.messages.Message
import ru.h1karo.sharecontrol.messages.MessageCause
import ru.h1karo.sharecontrol.messages.MessageChannel

internal class CommandAuthorizerTest {
    @Test
    fun `authorization denial replies once before lazy operation`() {
        val context = RecordingCommandContext(granted = false)
        val authorizer = CommandAuthorizer()
        var operationCalled = false

        val result =
            authorizer.authorize(
                context,
                "feature.action",
                Message("test", "denied", channel = MessageChannel.ACTION_BAR),
            ) {
                operationCalled = true
            }

        assertEquals(AuthorizationResult.Denied, result)
        assertFalse(operationCalled)
        val denial = Message("test", "denied", cause = MessageCause.PERMISSION_DENIAL)
        assertEquals(listOf("permission:feature.action", denial), context.events)
    }

    @Test
    fun `authorization success invokes operation once`() {
        val context = RecordingCommandContext(granted = true)
        val authorizer = CommandAuthorizer()
        var calls = 0

        val result =
            authorizer.authorize(context, "feature.action", Message("test", "denied")) {
                calls += 1
                "allowed"
            }

        assertEquals(AuthorizationResult.Allowed("allowed"), result)
        assertEquals(1, calls)
        assertTrue(context.events.contains("permission:feature.action"))
        assertEquals(1, context.events.size)
    }

    private class RecordingCommandContext(
        private val granted: Boolean,
    ) : CommandContext {
        val events = mutableListOf<Any>()

        override fun hasPermission(permission: String): Boolean {
            events += "permission:$permission"
            return granted
        }

        override fun reply(message: Message) {
            events += message
        }
    }
}

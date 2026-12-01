// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.messages

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import ru.h1karo.sharecontrol.command.CommandContext
import java.util.Locale

class MessageServiceTest {
    @Test
    fun `renders literal arguments with regional and configured locale fallback`() {
        val service = service()
        val argument = "<red>{player}</red>"

        val regionalRussian =
            service.render(
                Message("test", "value", mapOf("player" to argument)),
                Locale.forLanguageTag("ru-RU"),
            )
        val unsupported =
            service.render(
                Message("test", "value", mapOf("player" to argument)),
                Locale.GERMAN,
                Locale.forLanguageTag("en-GB"),
            )
        val baseFallback = service.render(Message("test", "denied"), Locale.forLanguageTag("ru-RU"))

        assertEquals("Региональный игрок $argument", regionalRussian.text)
        assertEquals("Regional player $argument", unsupported.text)
        assertEquals("Отказано", baseFallback.text)
        assertEquals(MessageChannel.CHAT, regionalRussian.channel)
    }

    @Test
    fun `applies prefix by cause and channel`() {
        val service = service()

        val denial =
            service.render(
                Message("test", "denied", cause = MessageCause.PERMISSION_DENIAL),
                Locale.ENGLISH,
            )
        val notice =
            service.render(
                Message("test", "denied", cause = MessageCause.STANDALONE_NOTICE),
                Locale.ENGLISH,
            )
        val actionBar =
            service.render(
                Message("test", "denied", cause = MessageCause.PERMISSION_DENIAL, channel = MessageChannel.ACTION_BAR),
                Locale.ENGLISH,
            )
        val log =
            service.render(
                Message("test", "denied", cause = MessageCause.STANDALONE_NOTICE, channel = MessageChannel.LOG),
                Locale.ENGLISH,
            )

        assertEquals("[ShareControl] Denied", denial.text)
        assertEquals("[ShareControl] Denied", notice.text)
        assertEquals("Denied", actionBar.text)
        assertEquals("Denied", log.text)
    }

    @Test
    fun `authorization denial replies once before lazy operation`() {
        val service = service()
        val context = RecordingCommandContext(granted = false)
        val authorizer = CommandAuthorizer(service)
        var operationCalled = false

        val result =
            authorizer.authorize(
                context,
                "feature.action",
                Message("test", "denied"),
            ) {
                operationCalled = true
            }

        assertEquals(AuthorizationResult.Denied, result)
        assertFalse(operationCalled)
        assertEquals(listOf("permission:feature.action", "reply:[ShareControl] Denied"), context.events)
    }

    @Test
    fun `authorization success invokes operation once`() {
        val context = RecordingCommandContext(granted = true)
        val authorizer = CommandAuthorizer(service())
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

    @Test
    fun `catalog validation reports mismatched argument names and file`() {
        val lifecycle =
            MessagesLifecycle(
                MessageCatalogStore(
                    setOf(MessageDomain("broken", MessageServiceTest::class.java, setOf("value"))),
                ),
            )

        val failure = assertThrows(IllegalArgumentException::class.java) { lifecycle.start() }

        assertTrue(failure.message.orEmpty().contains("broken"))
        assertTrue(failure.message.orEmpty().contains("value"))
        assertTrue(failure.message.orEmpty().contains("mismatched arguments"))
    }

    @Test
    fun `catalog parser reports malformed unicode escape with file path`() {
        val lifecycle =
            MessagesLifecycle(
                MessageCatalogStore(
                    setOf(MessageDomain("malformed", MessageServiceTest::class.java, setOf("value"))),
                ),
            )

        val failure = assertThrows(IllegalArgumentException::class.java) { lifecycle.start() }

        assertTrue(failure.message.orEmpty().contains("messages/malformed/en.properties"))
        assertTrue(failure.cause is IllegalArgumentException)
    }

    @Test
    fun `catalog parser reports duplicate key with file path`() {
        val lifecycle =
            MessagesLifecycle(
                MessageCatalogStore(
                    setOf(MessageDomain("duplicate", MessageServiceTest::class.java, setOf("value"))),
                ),
            )

        val failure = assertThrows(IllegalArgumentException::class.java) { lifecycle.start() }

        assertTrue(failure.message.orEmpty().contains("messages/duplicate/en.properties"))
        assertTrue(failure.message.orEmpty().contains("value"))
    }

    @Test
    fun `catalog parser rejects invalid utf8 with file path`() {
        val lifecycle =
            MessagesLifecycle(
                MessageCatalogStore(
                    setOf(MessageDomain("invalid-utf8", MessageServiceTest::class.java, setOf("value"))),
                ),
            )

        val failure = assertThrows(IllegalArgumentException::class.java) { lifecycle.start() }

        assertTrue(failure.message.orEmpty().contains("messages/invalid-utf8/en.properties"))
    }

    private fun service(): MessageService {
        val domain =
            MessageDomain(
                "test",
                MessageServiceTest::class.java,
                setOf("value", "denied"),
                setOf("ru-RU", "en-GB"),
            )
        val store = MessageCatalogStore(setOf(domain))
        store.loadAndValidate()
        return MessageService(store, MessageLocaleProvider { Locale.ENGLISH })
    }

    private class RecordingCommandContext(
        private val granted: Boolean,
    ) : CommandContext {
        override val locale: Locale = Locale.ENGLISH
        val events = mutableListOf<String>()

        override fun hasPermission(permission: String): Boolean {
            events += "permission:$permission"
            return granted
        }

        override fun reply(message: String) {
            events += "reply:$message"
        }
    }
}

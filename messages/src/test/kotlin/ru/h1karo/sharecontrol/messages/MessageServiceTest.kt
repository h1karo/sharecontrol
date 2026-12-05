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
    fun rejectsCaseVariantsOfTheSameRegionalLocaleBeforeLoadingResources() {
        val failure =
            assertThrows(IllegalArgumentException::class.java) {
                MessageDomain(
                    name = "test",
                    resourceOwner = MessageServiceTest::class.java,
                    expectedArguments = mapOf("value" to emptySet()),
                    regionalLocales = setOf("en-GB", "en-gb"),
                )
            }

        val message = failure.message.orEmpty()
        assertTrue(message.contains("domain 'test'"))
        assertTrue(message.contains("en-GB"))
        assertTrue(message.contains("en-gb"))
    }

    @Test
    fun rejectsMalformedRegionalLanguageTags() {
        for (locale in listOf("en-12", "en-US-GB")) {
            val failure =
                assertThrows(IllegalArgumentException::class.java) {
                    MessageDomain(
                        name = "test",
                        resourceOwner = MessageServiceTest::class.java,
                        expectedArguments = mapOf("value" to emptySet()),
                        regionalLocales = setOf(locale),
                    )
                }

            assertTrue(failure.message.orEmpty().contains("domain 'test'"))
            assertTrue(failure.message.orEmpty().contains(locale))
        }
    }

    @Test
    fun rejectsDistinctSpellingsOfTheSameCanonicalRegionalLocale() {
        val failure =
            assertThrows(IllegalArgumentException::class.java) {
                MessageDomain(
                    name = "test",
                    resourceOwner = MessageServiceTest::class.java,
                    expectedArguments = mapOf("value" to emptySet()),
                    regionalLocales = setOf("en-GB-oed", "en-GB-x-oed"),
                )
            }

        assertTrue(failure.message.orEmpty().contains("en-GB-oed"))
        assertTrue(failure.message.orEmpty().contains("en-GB-x-oed"))
    }

    @Test
    fun loadsRegionalResourceByDeclaredSpellingAndLooksItUpByCanonicalLocale() {
        val service = service()
        val rendered =
            service.render(
                Message("test", "value", mapOf("player" to "Mira")),
                Locale.forLanguageTag("en-GB-x-oed"),
            )

        assertEquals("Deprecated spelling resource Mira", rendered.text)
    }

    @Test
    fun looksUpValidExtendedRegionalLanguageTag() {
        val service = service()
        val rendered =
            service.render(
                Message("test", "value", mapOf("player" to "Mira")),
                Locale.forLanguageTag("en-GB-u-nu-latn"),
            )

        assertEquals("§aExtended regional player§r Mira", rendered.text)
    }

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
    fun sectionSignsInDisplayedArgumentsUseVisibleEscapes() {
        val messages = service()
        val argument = "A\u00a7aB &a<red>{player}\u00a7"
        val message = Message("test", "value", mapOf("player" to argument))
        val expected = "Player A\\u00A7aB &a<red>{player}\\u00A7"

        assertEquals(expected, messages.render(message, Locale.ENGLISH).text)
        assertEquals(expected, messages.render(message.copy(channel = MessageChannel.ACTION_BAR), Locale.ENGLISH).text)
        val logged = messages.render(message.copy(channel = MessageChannel.LOG), Locale.ENGLISH)
        assertEquals("Player $argument", logged.text)
    }

    @Test
    fun translatesOnlyLegacyCodesInTemplatesAndKeepsArgumentsLiteral() {
        val messages = service()
        val argument = "A&aB §cC &zD{player}"
        val message = Message("test", "colored", mapOf("player" to argument))

        assertEquals(
            "§cTrusted §aA&aB \\u00A7cC &zD{player}§l bold§r done &z",
            messages.render(message, Locale.ENGLISH).text,
        )
        assertEquals(
            "§cTrusted §aA&aB \\u00A7cC &zD{player}§l bold§r done &z",
            messages.render(message.copy(channel = MessageChannel.ACTION_BAR), Locale.ENGLISH).text,
        )
        assertEquals(
            "Trusted A&aB §cC &zD{player} bold done &z",
            messages.render(message.copy(channel = MessageChannel.LOG), Locale.ENGLISH).text,
        )
    }

    @Test
    fun doesNotFormLegacyCodesAcrossTemplateAndArgumentBoundary() {
        val messages = service()
        val rendered =
            messages.render(
                Message("test", "boundary", mapOf("player" to "a")),
                Locale.ENGLISH,
            )

        assertEquals("Code boundary &a", rendered.text)

        val sectionSignBoundary =
            messages.render(
                Message("test", "section-boundary", mapOf("player" to "a")),
                Locale.ENGLISH,
            )
        assertEquals("Code boundary \\u00A7a", sectionSignBoundary.text)
    }

    @Test
    fun doesNotRescanTextCreatedWhileRemovingCodesFromLogTemplates() {
        val logged =
            service().render(
                Message("test", "nested", mapOf("player" to "Mira"), channel = MessageChannel.LOG),
                Locale.ENGLISH,
            )

        assertEquals("Before {format} after Mira", logged.text)
    }

    @Test
    fun supportsTheLegacyColorAndDecorationCodes() {
        val messages = service()
        val message = Message("test", "codes")

        assertEquals(
            "§0§1§2§3§4§5§6§7§8§9§a§b§c§d§e§f§k§l§m§n§o§r &g &x",
            messages.render(message, Locale.ENGLISH).text,
        )
        assertEquals(
            " &g &x",
            messages.render(message.copy(channel = MessageChannel.LOG), Locale.ENGLISH).text,
        )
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
                    setOf(MessageDomain("broken", MessageServiceTest::class.java, mapOf("value" to setOf("player")))),
                ),
            )

        val failure = assertThrows(IllegalArgumentException::class.java) { lifecycle.start() }

        assertTrue(failure.message.orEmpty().contains("broken"))
        assertTrue(failure.message.orEmpty().contains("value"))
        assertTrue(failure.message.orEmpty().contains("mismatched arguments"))
    }

    @Test
    fun rejectsSameWrongArgumentInBothBaseLocales() {
        val domain =
            MessageDomain(
                name = "shared-typo",
                resourceOwner = MessageServiceTest::class.java,
                expectedArguments = mapOf("version" to setOf("version")),
            )
        val lifecycle = MessagesLifecycle(MessageCatalogStore(setOf(domain)))

        val failure = assertThrows(IllegalArgumentException::class.java) { lifecycle.start() }

        assertTrue(failure.message.orEmpty().contains("messages/shared-typo/en.properties"))
        assertTrue(failure.message.orEmpty().contains("key 'version'"))
        assertTrue(failure.message.orEmpty().contains("expected=[version]"))
        assertTrue(failure.message.orEmpty().contains("actual=[verison]"))
    }

    @Test
    fun `catalog parser reports malformed unicode escape with key and file path`() {
        val lifecycle =
            MessagesLifecycle(
                MessageCatalogStore(
                    setOf(MessageDomain("malformed", MessageServiceTest::class.java, mapOf("value" to emptySet()))),
                ),
            )

        val failure = assertThrows(IllegalArgumentException::class.java) { lifecycle.start() }

        assertTrue(failure.message.orEmpty().contains("messages/malformed/en.properties"))
        assertTrue(failure.message.orEmpty().contains("key 'value'"))
        assertTrue(failure.cause is IllegalArgumentException)
    }

    @Test
    fun `catalog parser reports duplicate key with file path`() {
        val lifecycle =
            MessagesLifecycle(
                MessageCatalogStore(
                    setOf(MessageDomain("duplicate", MessageServiceTest::class.java, mapOf("value" to emptySet()))),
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
                    setOf(MessageDomain("invalid-utf8", MessageServiceTest::class.java, mapOf("value" to emptySet()))),
                ),
            )

        val failure = assertThrows(IllegalArgumentException::class.java) { lifecycle.start() }

        assertTrue(failure.message.orEmpty().contains("'messages/invalid-utf8/en.properties' key 'value'"))
    }

    @Test
    fun rejectsEmptyBaseTranslation() {
        assertInvalidTranslation("empty", emptySet(), "en")
    }

    @Test
    fun rejectsWhitespaceInRegionalTranslation() {
        assertInvalidTranslation("empty-override", setOf("en-GB"), "en-GB")
    }

    @Test
    fun rejectsRegionalTranslationContainingOnlyLegacyFormatting() {
        assertInvalidTranslation("empty-override", setOf("ru-RU"), "ru-RU")
    }

    @Test
    fun acceptsTranslationWithOnlyAStyledArgument() {
        val message = Message("test", "colored", mapOf("player" to "&aMira"))
        assertEquals("§9&aMira§r", service().render(message, Locale.UK).text)
    }

    private fun assertInvalidTranslation(
        domainName: String,
        regionalLocales: Set<String>,
        invalidLocale: String,
    ) {
        val domain = MessageDomain(domainName, javaClass, mapOf("help" to emptySet()), regionalLocales)
        val lifecycle = MessagesLifecycle(MessageCatalogStore(setOf(domain)))
        val failure = assertThrows(IllegalArgumentException::class.java) { lifecycle.start() }

        val path = "messages/$domainName/$invalidLocale.properties"
        assertEquals("Catalog '$path' key 'help' has no content", failure.message)
    }

    private fun service(): MessageService {
        val domain =
            MessageDomain(
                name = "test",
                resourceOwner = MessageServiceTest::class.java,
                expectedArguments =
                    mapOf(
                        "value" to setOf("player"),
                        "colored" to setOf("player"),
                        "boundary" to setOf("player"),
                        "section-boundary" to setOf("player"),
                        "nested" to setOf("player"),
                        "codes" to emptySet(),
                        "denied" to emptySet(),
                    ),
                regionalLocales = setOf("ru-RU", "en-GB", "en-GB-oed", "en-GB-u-nu-latn"),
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

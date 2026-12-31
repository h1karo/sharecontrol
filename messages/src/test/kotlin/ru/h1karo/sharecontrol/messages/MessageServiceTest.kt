// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.messages

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import ru.h1karo.sharecontrol.messages.catalog.MessageCatalogStore
import java.nio.file.Path
import java.util.Locale

class MessageServiceTest {
    @Test
    fun rejectsBaseOverridesAndUnsupportedLanguages() {
        for (locale in listOf("EN", "ru", "de-DE")) {
            assertThrows(IllegalArgumentException::class.java) {
                MessageDomain("test", javaClass, mapOf("value" to emptySet()), setOf(locale))
            }
        }
    }

    @Test
    fun keepsRegionalResourceSpellingAndOrderAfterRegistration() {
        val tags = linkedSetOf("ru-RU", "en-GB")
        val names = mutableSetOf("player")
        val domain = MessageDomain("test", javaClass, mapOf("value" to names), tags)
        tags.clear()
        names.clear()

        assertEquals(listOf("ru-ru" to "ru-RU", "en-gb" to "en-GB"), domain.regionalLocaleResources.toList())
        assertEquals(setOf("player"), domain.expectedArguments.getValue("value"))
    }

    @Test
    fun retainsArgumentsUntilDeliveryAndWhenCopied() {
        val arguments = mutableMapOf("player" to "Mira")
        val message = Message("test", "value", arguments)
        arguments["player"] = "Kai"
        val copy = message.copy(arguments = arguments)
        arguments.clear()

        val service = service()
        assertEquals("Player Mira", service.resolve(message, Locale.ENGLISH).plainText())
        assertEquals("Player Kai", service.resolve(copy, Locale.ENGLISH).plainText())
        assertEquals(message, message.copy())
        assertEquals(message.hashCode(), message.copy().hashCode())
    }

    @Test
    fun activeSnapshotRetainsItsTranslationsAndEnglishFallback() {
        val names = mutableSetOf("player")
        val english = ReferenceTemplate("Hello {player}", names)
        val references = mutableMapOf("test.value" to english)
        val translations = mutableMapOf("test.denied" to "Нет")
        val installed = mutableMapOf("ru" to translations)
        val snapshot =
            MessageCatalogSnapshot(references, installed, LocaleSettings(), Path.of("config.yml"), emptyList())
        names.clear()
        references.clear()
        translations.clear()
        installed.clear()

        val service = MessageService { snapshot }
        val locale = Locale.forLanguageTag("ru")
        assertEquals("Нет", service.resolve(Message("test", "denied"), locale).plainText())
        val greeting = Message("test", "value", mapOf("player" to "Mira"))
        assertEquals("Hello Mira", service.resolve(greeting, locale).plainText())
        assertEquals(ReferenceTemplate("Hello {player}", setOf("player")), english)
    }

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
            service.resolve(
                Message("test", "value", mapOf("player" to "Mira")),
                Locale.forLanguageTag("en-GB-x-oed"),
            )

        assertEquals("Deprecated spelling resource Mira", rendered.plainText())
    }

    @Test
    fun looksUpValidExtendedRegionalLanguageTag() {
        val service = service()
        val rendered =
            service.resolve(
                Message("test", "value", mapOf("player" to "Mira")),
                Locale.forLanguageTag("en-GB-u-nu-latn"),
            )

        assertEquals("Extended regional player Mira", rendered.plainText())
    }

    @Test
    fun `renders literal arguments with locale selection and fallback`() {
        val service = service()
        val argument = "<red>{player}</red>"

        val regionalRussian =
            service.resolve(
                Message("test", "value", mapOf("player" to argument)),
                Locale.forLanguageTag("ru-RU"),
            )
        val unsupported =
            service(LocaleSettings(default = Locale.UK)).resolve(
                Message("test", "value", mapOf("player" to argument)),
                Locale.GERMAN,
            )
        val baseFallback = service.resolve(Message("test", "denied"), Locale.forLanguageTag("ru-RU"))

        assertEquals("Региональный игрок $argument", regionalRussian.plainText())
        assertEquals("Regional player $argument", unsupported.plainText())
        assertEquals("Denied", baseFallback.plainText())
        assertEquals(Message.Channel.CHAT, regionalRussian.channel)
    }

    @Test
    fun resolvesTheOriginalTemplateSeparatelyFromLiteralArguments() {
        val messages = service()
        val argument = "A&aB §cC &zD{player}"
        val message = Message("test", "colored", mapOf("player" to argument))

        for (channel in Message.Channel.entries) {
            val result = messages.resolve(message.copy(channel = channel), Locale.ENGLISH)
            assertEquals("§CTrusted &A{player}&L bold&R done &z", result.template)
            assertEquals(mapOf("player" to argument), result.arguments)
            assertEquals(channel, result.channel)
            assertEquals("Trusted A&aB §cC &zD{player} bold done &z", result.plainText())
        }
    }

    @Test
    fun rejectsMissingAndExtraArguments() {
        assertThrows(IllegalArgumentException::class.java) {
            service().resolve(Message("test", "value"), Locale.ENGLISH)
        }
        assertThrows(IllegalArgumentException::class.java) {
            service().resolve(Message("test", "denied", mapOf("extra" to "Mira")), Locale.ENGLISH)
        }
    }

    @Test
    fun doesNotRescanTextCreatedWhileRemovingCodesFromLogTemplates() {
        val logged =
            service().resolve(
                Message("test", "nested", mapOf("player" to "Mira"), channel = Message.Channel.LOG),
                Locale.ENGLISH,
            )

        assertEquals("Before {format} after Mira", logged.plainText())
    }

    @Test
    fun supportsTheLegacyColorAndDecorationCodes() {
        val messages = service()
        val message = Message("test", "codes")

        assertEquals(
            "&0&1&2&3&4&5&6&7&8&9&a&b&c&d&e&f&k&l&m&n&o&r &g &x",
            messages.resolve(message, Locale.ENGLISH).template,
        )
        assertEquals(
            " &g &x",
            messages.resolve(message.copy(channel = Message.Channel.LOG), Locale.ENGLISH).plainText(),
        )
    }

    @Test
    fun `applies prefix by cause and channel`() {
        val service = service()

        val denial =
            service.resolve(
                Message("test", "denied", cause = Message.Cause.PERMISSION_DENIAL),
                Locale.ENGLISH,
            )
        val notice =
            service.resolve(
                Message("test", "denied", cause = Message.Cause.STANDALONE_NOTICE),
                Locale.ENGLISH,
            )
        val actionBar =
            service.resolve(
                Message(
                    "test",
                    "denied",
                    cause = Message.Cause.PERMISSION_DENIAL,
                    channel = Message.Channel.ACTION_BAR,
                ),
                Locale.ENGLISH,
            )
        val log =
            service.resolve(
                Message("test", "denied", cause = Message.Cause.STANDALONE_NOTICE, channel = Message.Channel.LOG),
                Locale.ENGLISH,
            )

        assertEquals("[ShareControl] Denied", denial.plainText())
        assertEquals("[ShareControl] Denied", notice.plainText())
        assertEquals("Denied", actionBar.plainText())
        assertEquals("Denied", log.plainText())
    }

    @Test
    fun `catalog validation reports mismatched argument names and file`() {
        val store =
            MessageCatalogStore(
                setOf(MessageDomain("broken", MessageServiceTest::class.java, mapOf("value" to setOf("player")))),
            )

        val failure = assertThrows(IllegalArgumentException::class.java) { store.reference() }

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
        val store = MessageCatalogStore(setOf(domain))

        val failure = assertThrows(IllegalArgumentException::class.java) { store.reference() }

        assertTrue(failure.message.orEmpty().contains("messages/shared-typo/en.properties"))
        assertTrue(failure.message.orEmpty().contains("key 'version'"))
        assertTrue(failure.message.orEmpty().contains("expected=[version]"))
        assertTrue(failure.message.orEmpty().contains("actual=[verison]"))
    }

    @Test
    fun `catalog parser reports malformed unicode escape with key and file path`() {
        val store =
            MessageCatalogStore(
                setOf(MessageDomain("malformed", MessageServiceTest::class.java, mapOf("value" to emptySet()))),
            )

        val failure = assertThrows(IllegalArgumentException::class.java) { store.reference() }

        assertTrue(failure.message.orEmpty().contains("messages/malformed/en.properties"))
        assertTrue(failure.message.orEmpty().contains("key 'value'"))
        assertTrue(failure.cause is IllegalArgumentException)
    }

    @Test
    fun `catalog parser reports duplicate key with file path`() {
        val store =
            MessageCatalogStore(
                setOf(MessageDomain("duplicate", MessageServiceTest::class.java, mapOf("value" to emptySet()))),
            )

        val failure = assertThrows(IllegalArgumentException::class.java) { store.reference() }

        assertTrue(failure.message.orEmpty().contains("messages/duplicate/en.properties"))
        assertTrue(failure.message.orEmpty().contains("value"))
    }

    @Test
    fun `catalog parser rejects invalid utf8 with file path`() {
        val store =
            MessageCatalogStore(
                setOf(MessageDomain("invalid-utf8", MessageServiceTest::class.java, mapOf("value" to emptySet()))),
            )

        val failure = assertThrows(IllegalArgumentException::class.java) { store.reference() }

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
        assertEquals("&9{player}&r", service().resolve(message, Locale.UK).template)
    }

    private fun assertInvalidTranslation(
        domainName: String,
        regionalLocales: Set<String>,
        invalidLocale: String,
    ) {
        val domain = MessageDomain(domainName, javaClass, mapOf("help" to emptySet()), regionalLocales)
        val store = MessageCatalogStore(setOf(domain))
        val failure = assertThrows(IllegalArgumentException::class.java) { store.reference() }

        val path = "messages/$domainName/$invalidLocale.properties"
        assertEquals("Catalog '$path' key 'help' has no content", failure.message)
    }

    private fun service(settings: LocaleSettings = LocaleSettings()): MessageService {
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
        val snapshot = store.loadPackaged(settings)
        return MessageService { snapshot }
    }
}

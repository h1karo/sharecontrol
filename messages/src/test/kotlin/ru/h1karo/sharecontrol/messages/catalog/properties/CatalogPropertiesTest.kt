// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.messages.catalog.properties

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

internal class CatalogPropertiesTest {
    @Test
    fun reportsReadableKeyForInvalidUtf8InValue() {
        val invalidByte = byteArrayOf(0xff.toByte())
        val continued = listOf("previous=valid", """русский\ ключ=первая строка\""", "  текст ").joinToString("\r\n")
        val sources =
            mapOf(
                "version=bad " to "version",
                continued to "русский ключ",
            )

        for ((prefix, key) in sources) {
            val bytes = prefix.toByteArray() + invalidByte
            val failure =
                assertThrows(IllegalArgumentException::class.java) {
                    readCatalogProperties(PATH, bytes.inputStream())
                }

            assertTrue(failure.message.orEmpty().contains("'$PATH' key '$key'"))
            assertTrue(failure.cause is java.nio.charset.CharacterCodingException)
        }
    }

    @Test
    fun invalidUtf8InCommentOrIncompleteKeyIsNotAttributedToPreviousEntry() {
        for (prefix in listOf("version=ok\n# comment ", "version=ok\npartial")) {
            val bytes = prefix.toByteArray() + byteArrayOf(0xff.toByte())
            val failure =
                assertThrows(IllegalArgumentException::class.java) {
                    readCatalogProperties(PATH, bytes.inputStream())
                }

            assertTrue(failure.message.orEmpty().contains(PATH))
            assertTrue(" key '" !in failure.message.orEmpty())
        }
    }

    @Test
    fun reportsDecodedKeyOfMalformedContinuedEntry() {
        val source =
            """
            # Ignored \uQ123 \
            known=OK
            prefix\:\
                value=bad \u1\
                    2Q4
            next=OK
            """.trimIndent()

        val failure =
            assertThrows(IllegalArgumentException::class.java) {
                readCatalogProperties(PATH, source.byteInputStream())
            }

        val diagnostic = failure.message.orEmpty()
        assertTrue(diagnostic.contains(PATH))
        assertTrue(diagnostic.contains("key 'prefix:value'"))
    }

    @Test
    fun reportsKeyWithEscapedUnicodeSeparator() {
        val key = "prefix\u0085suffix"
        val source = "prefix\\\u0085suffix=\\u12Q4"
        val failure =
            assertThrows(IllegalArgumentException::class.java) {
                readCatalogProperties(PATH, source.byteInputStream())
            }

        assertTrue(failure.message.orEmpty().contains("key '$key'"))
    }

    @Test
    fun parsesEscapedSeparatorsUnicodeAndContinuationUsingPropertiesRules() {
        val source =
            """
            # Ignored \uQ123 \
            greeting\:\ title = Привет,\
                \ мир!
            paired\\=literal \\u12Q4
            hex = \u0041
            """.trimIndent()

        val catalog = readCatalogProperties(PATH, source.byteInputStream())

        assertEquals(
            mapOf("greeting: title" to "Привет, мир!", "paired\\" to """literal \u12Q4""", "hex" to "A"),
            catalog,
        )
    }

    @Test
    fun keepsPhysicalSpansAndReadableKeysWhenAnAdjacentEntryIsMalformed() {
        val valid = """base.long\.key = first\""" + "\r\n" + """    \ second""" + "\r\n"
        val invalid = """base.bad=bad \u1\""" + "\n  2Q4\r"
        val next = "rules.next=\u0422екст"
        val comment = "# comment ending in \\\r\n"
        val source = comment + valid + invalid + next

        val document = parseInstalledCatalog(source)

        assertEquals("\r\n", document.newline)
        assertEquals(listOf("base.long.key", "base.bad", "rules.next"), document.entries.map(CatalogEntry::key))
        assertEquals(listOf("first second", null, "Текст"), document.entries.map(CatalogEntry::value))
        assertTrue(
            document.entries[1]
                .problem
                .orEmpty()
                .contains("Malformed"),
        )
        assertEquals(listOf(valid, invalid, next), document.entries.map { source.substring(it.start, it.end) })
    }

    @Test
    fun encodesPropertiesWithLeadingSpacesEscapesAndLineBreaks() {
        val value = """ first\path""" + "\nsecond\tline"
        val encoded = catalogProperty("base.key: extra", value)
        val expected = """base.key\:\ extra=\ first\\path\nsecond\tline"""

        assertEquals(expected, encoded)
        val decoded = readCatalogProperties(PATH, encoded.byteInputStream())
        assertEquals(mapOf("base.key: extra" to value), decoded)
    }

    private companion object {
        const val PATH = "messages/test/en.properties"
    }
}

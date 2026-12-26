// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.messages

import java.io.StringReader
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.util.HexFormat
import java.util.Properties

internal data class CatalogEntry(
    val key: String?,
    val value: String?,
    val problem: String?,
    val start: Int,
    val end: Int,
)

/** A duplicate still has independently readable values and parse errors. */
internal fun List<CatalogEntry>.translationProblems(template: ReferenceTemplate?): List<String> =
    mapNotNull { entry -> entry.problem ?: template?.problem(checkNotNull(entry.value)) }.distinct()

/** Physical source and logical entries. A byte-mapped source preserves undecodable bytes at their original offsets. */
internal data class CatalogDocument(
    val source: String,
    val entries: List<CatalogEntry>,
    val newline: String,
    private val byteMapped: Boolean,
    val hasUnterminatedContinuation: Boolean,
) {
    fun reparse(source: String): CatalogDocument = parseInstalledCatalog(source, byteMapped)

    fun fileBytes(source: String = this.source): ByteArray {
        val charset = if (byteMapped) Charsets.ISO_8859_1 else Charsets.UTF_8
        return source.toByteArray(charset)
    }

    fun propertyLine(
        key: String,
        value: String,
    ): String {
        val line = catalogProperty(key, value)
        return if (byteMapped) line.toByteArray(Charsets.UTF_8).toString(Charsets.ISO_8859_1) else line
    }
}

internal fun readInstalledCatalog(path: Path): CatalogDocument {
    val bytes = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS).use { it.readBytes() }
    return try {
        parseInstalledCatalog(ByteBuffer.wrap(bytes).decodeUtf8())
    } catch (failure: CharacterCodingException) {
        // Properties syntax uses ASCII delimiters. Mapping each byte to a character preserves
        // physical spans, including malformed bytes, while each property is decoded independently.
        val document = parseInstalledCatalog(bytes.toString(Charsets.ISO_8859_1), byteMapped = true)
        if (document.entries.none { it.key != null }) {
            throw failure
        }

        document
    }
}

private val PHYSICAL_LINE = Regex("""[^\r\n]*(?:\r\n|[\r\n]|$)""")
private val LINE_ENDING = Regex("""\r\n|[\r\n]""")

internal fun parseInstalledCatalog(source: String): CatalogDocument = parseInstalledCatalog(source, byteMapped = false)

private fun parseInstalledCatalog(
    source: String,
    byteMapped: Boolean,
): CatalogDocument {
    val entries = mutableListOf<CatalogEntry>()
    var entryStart: Int? = null
    var logicalLength = 0
    val lines = PHYSICAL_LINE.findAll(source).takeWhile { it.value.isNotEmpty() }
    for (match in lines) {
        val line = match.value.trimEnd('\r', '\n').trimStart(' ', '\t', '\u000c')
        if (logicalLength == 0 && (line.isEmpty() || line.isComment())) {
            entryStart = null
            continue
        }

        val start = entryStart ?: match.range.first
        if (line.takeLastWhile { it == '\\' }.length % 2 == 1) {
            entryStart = start
            logicalLength += line.length - 1
        } else {
            parseEntry(source, start, match.range.last + 1, byteMapped)?.let(entries::add)
            entryStart = null
            logicalLength = 0
        }
    }

    val hasUnterminatedContinuation = entryStart != null
    entryStart?.let { parseEntry(source, it, source.length, byteMapped)?.let(entries::add) }
    val newline = LINE_ENDING.find(source)?.value ?: "\n"
    return CatalogDocument(source, entries, newline, byteMapped, hasUnterminatedContinuation)
}

private fun parseEntry(
    source: String,
    start: Int,
    end: Int,
    byteMapped: Boolean,
): CatalogEntry? {
    val span = source.substring(start, end)
    if (!byteMapped) {
        return parseProperty(span, start, end)
    }

    val bytes = span.toByteArray(Charsets.ISO_8859_1)
    val input = ByteBuffer.wrap(bytes)
    return try {
        parseProperty(input.decodeUtf8(), start, end)
    } catch (_: CharacterCodingException) {
        val prefix = String(bytes, 0, input.position(), Charsets.UTF_8)
        CatalogEntry(keyBeforeInvalidByte(prefix), null, "Malformed UTF-8", start, end)
    }
}

private fun ByteBuffer.decodeUtf8(): String =
    StandardCharsets.UTF_8
        .newDecoder()
        .decode(this)
        .toString()

private fun parseProperty(
    property: String,
    start: Int,
    end: Int,
): CatalogEntry? {
    val properties = Properties()
    try {
        properties.load(StringReader(property))
    } catch (failure: IllegalArgumentException) {
        return CatalogEntry(malformedKey(property), null, failure.message ?: "Malformed property", start, end)
    }

    return when (properties.size) {
        0 -> {
            null
        }

        1 -> {
            val key = properties.stringPropertyNames().single()
            CatalogEntry(key, properties.getProperty(key), null, start, end)
        }

        else -> {
            CatalogEntry(null, null, "Ambiguous property boundaries", start, end)
        }
    }
}

internal fun catalogProperty(
    key: String,
    value: String,
): String = "${escapeProperty(key, key = true)}=${escapeProperty(value, key = false)}"

private val PROPERTY_ESCAPES =
    mapOf('\\' to "\\\\", '\t' to "\\t", '\n' to "\\n", '\r' to "\\r", '\u000c' to "\\f")
private val PROPERTY_HEX = HexFormat.of()

private fun escapeProperty(
    text: String,
    key: Boolean,
): String =
    buildString {
        for ((index, char) in text.withIndex()) {
            when {
                char in PROPERTY_ESCAPES -> {
                    append(PROPERTY_ESCAPES.getValue(char))
                }

                char.isISOControl() || char.isSurrogate() -> {
                    append("\\u").append(PROPERTY_HEX.toHexDigits(char))
                }

                else -> {
                    val leadingSpace = index == 0 && char == ' '
                    val keySeparator = key && char in " =:#!"
                    if (leadingSpace || keySeparator) {
                        append('\\')
                    }

                    append(char)
                }
            }
        }
    }

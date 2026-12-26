// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.messages

import java.io.IOException
import java.io.InputStream
import java.io.StringReader
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.StandardCharsets
import java.util.Properties

internal fun readCatalogProperties(
    path: String,
    stream: InputStream,
): Map<String, String> {
    val source = readUtf8(path, stream)
    val properties = DuplicateCheckingProperties(path)
    try {
        properties.load(StringReader(source))
    } catch (failure: DuplicateCatalogKeyException) {
        throw failure
    } catch (failure: IllegalArgumentException) {
        val location = malformedKey(source)?.let { " key '$it'" }.orEmpty()
        throw IllegalArgumentException("Failed to load catalog '$path'$location: ${failure.message}", failure)
    }

    return properties.stringPropertyNames().associateWith(properties::getProperty)
}

private fun readUtf8(
    path: String,
    stream: InputStream,
): String {
    val bytes =
        try {
            stream.use { it.readBytes() }
        } catch (failure: IOException) {
            throw IllegalArgumentException("Failed to load catalog '$path': ${failure.message}", failure)
        }
    val input = ByteBuffer.wrap(bytes)
    return try {
        StandardCharsets.UTF_8
            .newDecoder()
            .decode(input)
            .toString()
    } catch (failure: CharacterCodingException) {
        // On a decoding error the buffer points at the first malformed byte.
        val prefix = String(bytes, 0, input.position(), StandardCharsets.UTF_8)
        val key = keyBeforeInvalidByte(prefix)
        val location = key?.let { " key '$it'" }.orEmpty()
        throw IllegalArgumentException("Failed to load catalog '$path'$location: ${failure.message}", failure)
    }
}

internal fun keyBeforeInvalidByte(prefix: String): String? {
    // Stand in for the bad byte so a trailing backslash is not treated as an end-of-line continuation.
    val entry = logicalEntries(prefix + "x").last()
    val key = propertyKey(entry)
    return if (entry.isComment() || key.length == entry.length) null else decodedKey(key)
}

/** Reassemble logical entries for diagnostics. Properties owns normal parsing and escape decoding. */
private fun logicalEntries(source: String): Sequence<String> =
    sequence {
        val entry = StringBuilder()
        for (line in source.lineSequence()) {
            val trimmed = line.trimStart(' ', '\t', '\u000c')
            if (entry.isEmpty() && trimmed.isComment()) {
                yield(trimmed)
                continue
            }

            entry.append(trimmed)
            if (trimmed.takeLastWhile { it == '\\' }.length % 2 == 1) {
                entry.setLength(entry.length - 1)
            } else {
                yield(entry.toString())
                entry.clear()
            }
        }

        if (entry.isNotEmpty()) {
            yield(entry.toString())
        }
    }

internal fun String.isComment(): Boolean = startsWith('#') || startsWith('!')

internal fun malformedKey(source: String): String? =
    logicalEntries(source).firstNotNullOfOrNull { entry ->
        try {
            Properties().load(StringReader(entry))
            null
        } catch (_: IllegalArgumentException) {
            decodedKey(propertyKey(entry))
        }
    }

private fun decodedKey(encodedKey: String): String =
    try {
        val keyOnly = Properties()
        keyOnly.load(StringReader("$encodedKey="))
        keyOnly.stringPropertyNames().single()
    } catch (_: IllegalArgumentException) {
        encodedKey
    }

private class DuplicateCheckingProperties(
    private val path: String,
) : Properties() {
    override fun put(
        key: Any,
        value: Any,
    ): Any? {
        if (containsKey(key)) {
            throw DuplicateCatalogKeyException("Catalog '$path' contains duplicate key '$key'")
        }

        return super.put(key, value)
    }
}

private class DuplicateCatalogKeyException(
    message: String,
) : IllegalArgumentException(message)

private fun propertyKey(entry: String): String {
    var escaped = false
    for ((index, char) in entry.withIndex()) {
        if (!escaped && char in "=: \t\u000c") {
            return entry.substring(0, index)
        }

        escaped = !escaped && char == '\\'
    }

    return entry
}

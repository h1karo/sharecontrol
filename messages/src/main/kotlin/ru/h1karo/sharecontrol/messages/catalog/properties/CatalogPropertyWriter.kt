// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.messages.catalog.properties

import java.util.HexFormat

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
                    if (char.needsEscape(index, key)) {
                        append('\\')
                    }

                    append(char)
                }
            }
        }
    }

private fun Char.needsEscape(
    index: Int,
    key: Boolean,
): Boolean {
    val leadingSpace = index == 0 && this == ' '
    return leadingSpace || (key && this in " =:#!")
}

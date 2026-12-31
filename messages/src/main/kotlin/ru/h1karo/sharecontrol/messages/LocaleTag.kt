// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.messages

import java.util.IllformedLocaleException
import java.util.Locale

/** A supported input is a well-formed tag with an actual language. Underscores are accepted as separators. */
fun parseLocaleTag(tag: String): Locale? =
    try {
        Locale
            .Builder()
            .setLanguageTag(tag.replace('_', '-'))
            .build()
            .takeIf { it.language.isNotEmpty() }
    } catch (_: IllformedLocaleException) {
        null
    }

internal fun Locale.toLocaleKey(): String = toLanguageTag().lowercase(Locale.ROOT)

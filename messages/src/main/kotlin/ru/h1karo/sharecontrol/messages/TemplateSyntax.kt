// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.messages

val ARGUMENT_PATTERN = Regex("\\{([A-Za-z][A-Za-z0-9_]*)}")
private val LEGACY_CODE_PATTERN = Regex("[&§][0-9a-fk-orA-FK-OR]")
val MESSAGE_TOKEN_PATTERN = Regex(ARGUMENT_PATTERN.pattern + "|" + LEGACY_CODE_PATTERN.pattern + "|§")

internal fun hasTemplateContent(template: String): Boolean = LEGACY_CODE_PATTERN.replace(template, "").isNotBlank()

internal fun argumentNames(text: String) = ARGUMENT_PATTERN.findAll(text).map { it.groupValues[1] }.toSet()

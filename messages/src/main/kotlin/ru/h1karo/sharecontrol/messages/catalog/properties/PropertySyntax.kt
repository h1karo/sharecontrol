// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.messages.catalog.properties

internal fun String.isComment(): Boolean = startsWith('#') || startsWith('!')

internal fun String.continuesProperty(): Boolean = takeLastWhile { it == '\\' }.length % 2 == 1

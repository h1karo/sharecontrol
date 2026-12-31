// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.messages.catalog.properties

internal data class CatalogEntry(
    val key: String?,
    val value: String?,
    val problem: String?,
    val start: Int,
    val end: Int,
)

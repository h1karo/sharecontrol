// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.messages

import java.nio.file.Path

data class CatalogDiagnostic(
    val locale: String,
    val path: Path,
    val key: String?,
    val reason: String,
) {
    override fun toString(): String {
        val entry = key?.let { " key '$it'" }.orEmpty()
        return "Locale '$locale' at '$path'$entry: $reason"
    }
}

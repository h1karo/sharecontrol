// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.messages.maintenance

import java.nio.file.Path

internal data class LocaleTarget(
    val path: Path,
    val tag: String,
    val normalizedTag: String,
    val language: String,
) {
    val displayPath: String
        get() = path.toString()
}

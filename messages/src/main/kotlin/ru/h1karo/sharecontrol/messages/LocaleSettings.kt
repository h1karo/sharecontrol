// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.messages

import java.util.Locale

data class LocaleSettings(
    val console: Locale = Locale.ENGLISH,
    val default: Locale = Locale.ENGLISH,
    val mode: Mode = Mode.AUTO,
) {
    enum class Mode {
        AUTO,
        FORCE,
    }
}

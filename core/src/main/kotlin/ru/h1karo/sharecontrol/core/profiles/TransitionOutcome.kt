// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.core.profiles

enum class TransitionOutcome {
    ALLOWED,
    STARTED,
    DENIED,
    TEMPORARY_ITEMS,
    PENDING,
    QUARANTINED,
}

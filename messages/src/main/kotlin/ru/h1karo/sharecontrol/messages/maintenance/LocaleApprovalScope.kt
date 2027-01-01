// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.messages.maintenance

sealed interface LocaleApprovalScope {
    data class Key(
        val key: String,
    ) : LocaleApprovalScope

    data class Domain(
        val domain: String,
    ) : LocaleApprovalScope

    data object All : LocaleApprovalScope
}

internal fun LocaleApprovalScope.includes(key: String?): Boolean =
    when (this) {
        is LocaleApprovalScope.Key -> key == this.key
        is LocaleApprovalScope.Domain -> key != null && '.' in key && key.substringBefore('.') == domain
        LocaleApprovalScope.All -> true
    }

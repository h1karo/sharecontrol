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

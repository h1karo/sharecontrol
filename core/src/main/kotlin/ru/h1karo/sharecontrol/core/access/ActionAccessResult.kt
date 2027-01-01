// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.core.access

sealed interface ActionAccessResult {
    data object Allowed : ActionAccessResult

    data class Denied(
        val reason: AccessDenialReason,
        val cause: RuntimeException? = null,
    ) : ActionAccessResult {
        init {
            require((reason == AccessDenialReason.PROVIDER_FAILURE) == (cause != null)) {
                "Only a provider failure requires a cause"
            }
        }

        enum class AccessDenialReason {
            ACTION_NOT_REGISTERED,
            SENDER_NOT_ALLOWED,
            PERMISSION_NOT_GRANTED,
            PROVIDER_FAILURE,
        }
    }
}

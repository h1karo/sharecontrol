// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.updates

import ru.h1karo.sharecontrol.messages.Message

/** Server-thread registrations. Closing a handle removes only its own registration. */
interface UpdatePlatform {
    /** Queue a reply on the settings thread while the platform accepts tasks. */
    fun enqueueDelivery(task: Runnable)

    /** Apply the initial settings before returning. Scope every prepared change with use. */
    fun observeSettings(prepare: (UpdateSettings) -> PreparedUpdateChange): AutoCloseable

    /** Run after one interval and repeat until closed. */
    fun repeat(
        minutes: Int,
        refresh: () -> Unit,
    ): AutoCloseable

    fun onJoin(notice: (checkPermission: (String) -> Boolean) -> Message?): AutoCloseable
}

// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.updates

import ru.h1karo.sharecontrol.messages.Message
import java.util.concurrent.Executor

data class UpdateSettings(
    val backgroundChecks: Boolean = true,
    val intervalMinutes: Int = 360,
    val notifyOnJoin: Boolean = true,
) {
    init {
        require(intervalMinutes > 0)
    }
}

/** Server-thread registrations. Closing a handle removes only its own registration. */
interface UpdatePlatform {
    /** Run queued replies on the same thread that applies settings. */
    val delivery: Executor

    /** Prepare before publishing a snapshot, then run the activation with the new catalogs in place. */
    fun observeSettings(prepare: (UpdateSettings) -> Runnable): AutoCloseable

    /** Run after one interval and repeat until closed. */
    fun repeat(
        minutes: Int,
        refresh: () -> Unit,
    ): AutoCloseable

    fun onJoin(notice: (checkPermission: (String) -> Boolean) -> Message?): AutoCloseable
}

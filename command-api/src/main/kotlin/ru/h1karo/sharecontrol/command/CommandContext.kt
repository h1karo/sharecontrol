// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.command

import ru.h1karo.sharecontrol.messages.Message

interface CommandContext {
    /** Resolves access on the platform thread and reports technical failures before returning a denial. */
    fun checkPermissionAndReportFailure(permission: String): Boolean

    /**
     * Queues a message for localization at delivery. A deferred caller may invoke this off-thread.
     * The platform delivers it when the sender is still available and the plugin is active.
     */
    fun reply(message: Message)
}

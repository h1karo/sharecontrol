// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.command

import ru.h1karo.sharecontrol.messages.Message

interface CommandContext {
    /** Checks access while handling the command on its platform thread. */
    fun hasPermission(permission: String): Boolean

    /**
     * Queues a message for localization at delivery. A deferred caller may invoke this off-thread.
     * The platform delivers it when the sender is still available and the plugin is active.
     */
    fun reply(message: Message)
}

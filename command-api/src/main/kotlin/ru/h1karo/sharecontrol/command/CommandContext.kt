// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.command

import java.util.Locale

interface CommandContext {
    /** The sender locale captured when the command is dispatched. */
    val locale: Locale

    /** Checks access while handling the command on its platform thread. */
    fun hasPermission(permission: String): Boolean

    /**
     * Sends a formatted reply. A deferred caller may invoke this off-thread.
     * The platform delivers it when the sender is still available and the plugin is active.
     */
    fun reply(message: String)
}

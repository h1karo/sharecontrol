// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.command

import java.util.Locale

interface CommandContext {
    /** The current player locale, or null for a non-player sender. Read on the platform thread. */
    val locale: Locale?

    /** Checks access while handling the command on its platform thread. */
    fun hasPermission(permission: String): Boolean

    /**
     * Sends a formatted reply. A deferred caller may invoke this off-thread.
     * The platform delivers it when the sender is still available and the plugin is active.
     */
    fun reply(message: String)

    /**
     * Formats a reply with the recipient's locale. Platforms that defer delivery also defer formatting
     * until they can read the available recipient's current locale on the delivery thread.
     */
    fun replyLocalized(message: (Locale?) -> String) {
        reply(message(locale))
    }
}

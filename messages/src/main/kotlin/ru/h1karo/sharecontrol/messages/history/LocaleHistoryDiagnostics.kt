// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.messages.history

import java.io.IOException
import java.util.logging.Level
import java.util.logging.Logger

/** A logging handler must not change the result of a completed or refused publication. */
@Suppress("TooGenericExceptionCaught")
internal fun Logger.warnHistory(
    message: String,
    failure: IOException? = null,
) {
    try {
        log(Level.WARNING, message, failure)
    } catch (diagnostic: RuntimeException) {
        failure?.addSuppressed(diagnostic)
    }
}

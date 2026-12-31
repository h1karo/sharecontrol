// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.command

import ru.h1karo.sharecontrol.messages.Message
import java.util.concurrent.atomic.AtomicLong

internal class PaperReplySession {
    private val currentId = AtomicLong()

    fun begin(): Long = currentId.incrementAndGet()

    fun invalidate() {
        currentId.incrementAndGet()
    }

    fun isCurrent(sessionId: Long): Boolean = currentId.get() == sessionId
}

internal fun deferredReply(
    message: Message,
    deliver: (Message) -> Unit,
): Runnable {
    val queued = message.copy(arguments = message.arguments.toMap())
    return Runnable { deliver(queued) }
}

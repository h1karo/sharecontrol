// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.command

import ru.h1karo.sharecontrol.messages.Message
import ru.h1karo.sharecontrol.messages.MessageDomain

internal object BaseMessages {
    private const val DOMAIN = "base"
    private const val HELP = "help"
    private const val VERSION = "version"
    private const val USAGE = "usage"
    private const val NO_PERMISSION = "no-permission"

    val domain =
        MessageDomain(
            name = DOMAIN,
            resourceOwner = BaseMessages::class.java,
            expectedArguments =
                mapOf(
                    HELP to emptySet(),
                    VERSION to setOf("version"),
                    USAGE to setOf("branches"),
                    NO_PERMISSION to emptySet(),
                ),
        )

    fun help(): Message = Message(DOMAIN, HELP)

    fun version(version: String): Message = Message(DOMAIN, VERSION, mapOf("version" to version))

    fun usage(branches: String): Message = Message(DOMAIN, USAGE, mapOf("branches" to branches))

    fun denied(): Message = Message(DOMAIN, NO_PERMISSION)
}

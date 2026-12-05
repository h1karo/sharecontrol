// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.updates

import ru.h1karo.sharecontrol.messages.MessageDomain
import ru.h1karo.sharecontrol.updates.command.UpdateCheckCommand

internal val UPDATE_MESSAGE_DOMAIN =
    MessageDomain(
        name = UpdateCheckCommand.DOMAIN,
        resourceOwner = UpdateCheckCommand::class.java,
        expectedArguments =
            mapOf(
                UpdateCheckCommand.USAGE to emptySet(),
                UpdateCheckCommand.PERMISSION_DENIED to setOf("permission"),
                UpdateCheckCommand.ENVIRONMENT_UNAVAILABLE to emptySet(),
                UpdateCheckCommand.UPDATE_AVAILABLE to setOf("version", "file"),
                UpdateCheckCommand.CURRENT to setOf("version"),
                UpdateCheckCommand.NO_COMPATIBLE_BUILD to emptySet(),
                UpdateCheckCommand.SOURCE_UNAVAILABLE to emptySet(),
            ),
    )

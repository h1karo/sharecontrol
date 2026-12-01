// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.updates

import ru.h1karo.sharecontrol.messages.MessageDomain
import ru.h1karo.sharecontrol.updates.command.UpdateCheckCommand

internal val UPDATE_MESSAGE_DOMAIN =
    MessageDomain(
        name = UpdateCheckCommand.DOMAIN,
        resourceOwner = UpdateCheckCommand::class.java,
        requiredKeys =
            setOf(
                UpdateCheckCommand.USAGE,
                UpdateCheckCommand.PERMISSION_DENIED,
                UpdateCheckCommand.ENVIRONMENT_UNAVAILABLE,
                UpdateCheckCommand.UPDATE_AVAILABLE,
                UpdateCheckCommand.CURRENT,
                UpdateCheckCommand.NO_COMPATIBLE_BUILD,
                UpdateCheckCommand.SOURCE_UNAVAILABLE,
            ),
    )

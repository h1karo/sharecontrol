// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.updates

import ru.h1karo.sharecontrol.messages.Message
import ru.h1karo.sharecontrol.messages.MessageDomain
import ru.h1karo.sharecontrol.updates.command.UpdateCheckCommand
import ru.h1karo.sharecontrol.updates.command.UpdateCheckCommand.Companion.CURRENT
import ru.h1karo.sharecontrol.updates.command.UpdateCheckCommand.Companion.NO_COMPATIBLE_BUILD
import ru.h1karo.sharecontrol.updates.command.UpdateCheckCommand.Companion.SOURCE_UNAVAILABLE
import ru.h1karo.sharecontrol.updates.command.UpdateCheckCommand.Companion.UPDATE_AVAILABLE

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

internal fun updateMessage(
    key: String,
    arguments: Map<String, String> = emptyMap(),
): Message = Message(domain = UpdateCheckCommand.DOMAIN, key = key, arguments = arguments)

internal fun updateResultMessage(
    input: SelectionInput,
    result: SelectionResult,
): Message =
    when (result) {
        is SelectionResult.Update -> {
            updateMessage(UPDATE_AVAILABLE, mapOf("version" to result.version, "file" to result.artifact.file))
        }

        is SelectionResult.Current -> {
            updateMessage(CURRENT, mapOf("version" to input.installedVersion))
        }

        SelectionResult.NoCompatibleBuild -> {
            updateMessage(NO_COMPATIBLE_BUILD)
        }

        is SelectionResult.Unavailable -> {
            updateMessage(SOURCE_UNAVAILABLE)
        }
    }

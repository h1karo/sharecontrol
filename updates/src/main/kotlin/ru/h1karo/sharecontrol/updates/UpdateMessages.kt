// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.updates

import ru.h1karo.sharecontrol.messages.Message
import ru.h1karo.sharecontrol.messages.MessageDomain
import ru.h1karo.sharecontrol.updates.release.SelectionInput
import ru.h1karo.sharecontrol.updates.release.SelectionResult

internal object UpdateMessages {
    const val DOMAIN = "updates"
    const val USAGE = "usage"
    const val PERMISSION_DENIED = "permission-denied"
    const val ENVIRONMENT_UNAVAILABLE = "environment-unavailable"
    const val UPDATE_AVAILABLE = "update-available"
    const val CURRENT = "current"
    const val NO_COMPATIBLE_BUILD = "no-compatible-build"
    const val SOURCE_UNAVAILABLE = "source-unavailable"

    val domain =
        MessageDomain(
            name = DOMAIN,
            resourceOwner = UpdateMessages::class.java,
            expectedArguments =
                mapOf(
                    USAGE to emptySet(),
                    PERMISSION_DENIED to setOf("permission"),
                    ENVIRONMENT_UNAVAILABLE to emptySet(),
                    UPDATE_AVAILABLE to setOf("version", "file"),
                    CURRENT to setOf("version"),
                    NO_COMPATIBLE_BUILD to emptySet(),
                    SOURCE_UNAVAILABLE to emptySet(),
                ),
        )

    fun updateMessage(
        key: String,
        arguments: Map<String, String> = emptyMap(),
    ): Message = Message(domain = DOMAIN, key = key, arguments = arguments)

    fun updateResultMessage(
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
}

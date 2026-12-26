// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.updates.command

import com.google.inject.Inject
import ru.h1karo.sharecontrol.command.CommandAuthorizer
import ru.h1karo.sharecontrol.command.CommandBranch
import ru.h1karo.sharecontrol.command.CommandContext
import ru.h1karo.sharecontrol.updates.SelectionInput
import ru.h1karo.sharecontrol.updates.UpdateCheckService
import ru.h1karo.sharecontrol.updates.UpdateEnvironment
import ru.h1karo.sharecontrol.updates.UpdatePermissions
import ru.h1karo.sharecontrol.updates.UpdatePlatform
import ru.h1karo.sharecontrol.updates.updateMessage
import ru.h1karo.sharecontrol.updates.updateResultMessage

/** Handles the feature-owned `/sc update check` command. */
internal class UpdateCheckCommand
    @Inject
    constructor(
        private val environment: UpdateEnvironment,
        private val service: UpdateCheckService,
        private val authorizer: CommandAuthorizer,
        private val platform: UpdatePlatform,
    ) : CommandBranch {
        override fun execute(
            context: CommandContext,
            arguments: List<String>,
        ): Boolean {
            if (!isCheckCommand(arguments)) {
                context.reply(updateMessage(USAGE))
                return true
            }

            authorizer.authorize(
                context = context,
                permission = PERMISSION,
                denial = updateMessage(PERMISSION_DENIED, mapOf("permission" to PERMISSION)),
            ) {
                handleAuthorized(context, environment.selectionInput())
            }

            return true
        }

        private fun handleAuthorized(
            context: CommandContext,
            input: SelectionInput?,
        ) {
            if (input == null) {
                context.reply(updateMessage(ENVIRONMENT_UNAVAILABLE))
                return
            }

            service.checkAndDeliver(input, platform.delivery) { result ->
                context.reply(updateResultMessage(input, result))
            }
        }

        private fun isCheckCommand(arguments: List<String>): Boolean =
            arguments.size == 1 && arguments.single().equals("check", ignoreCase = true)

        companion object {
            const val PERMISSION = UpdatePermissions.UPDATE_CHECK
            const val DOMAIN = "updates"
            const val USAGE = "usage"
            const val PERMISSION_DENIED = "permission-denied"
            const val ENVIRONMENT_UNAVAILABLE = "environment-unavailable"
            const val UPDATE_AVAILABLE = "update-available"
            const val CURRENT = "current"
            const val NO_COMPATIBLE_BUILD = "no-compatible-build"
            const val SOURCE_UNAVAILABLE = "source-unavailable"
        }
    }

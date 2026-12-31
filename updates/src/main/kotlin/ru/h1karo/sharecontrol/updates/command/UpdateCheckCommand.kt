// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.updates.command

import com.google.inject.Inject
import ru.h1karo.sharecontrol.command.CommandAuthorizer
import ru.h1karo.sharecontrol.command.CommandBranch
import ru.h1karo.sharecontrol.command.CommandContext
import ru.h1karo.sharecontrol.updates.UpdateCheckService
import ru.h1karo.sharecontrol.updates.UpdateEnvironment
import ru.h1karo.sharecontrol.updates.UpdateMessages.ENVIRONMENT_UNAVAILABLE
import ru.h1karo.sharecontrol.updates.UpdateMessages.PERMISSION_DENIED
import ru.h1karo.sharecontrol.updates.UpdateMessages.USAGE
import ru.h1karo.sharecontrol.updates.UpdateMessages.updateMessage
import ru.h1karo.sharecontrol.updates.UpdateMessages.updateResultMessage
import ru.h1karo.sharecontrol.updates.UpdatePermissions
import ru.h1karo.sharecontrol.updates.release.SelectionInput

/** Handles the feature-owned `/sc update check` command. */
internal class UpdateCheckCommand
    @Inject
    constructor(
        private val environment: UpdateEnvironment,
        private val service: UpdateCheckService,
        private val authorizer: CommandAuthorizer,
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

            service.checkAndDeliver(input) { result ->
                context.reply(updateResultMessage(input, result))
            }
        }

        private fun isCheckCommand(arguments: List<String>): Boolean =
            arguments.size == 1 && arguments.single().equals("check", ignoreCase = true)

        companion object {
            const val PERMISSION = UpdatePermissions.UPDATE_CHECK
        }
    }

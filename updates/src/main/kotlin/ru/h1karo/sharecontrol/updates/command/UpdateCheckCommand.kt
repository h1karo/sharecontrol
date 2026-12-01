// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.updates.command

import com.google.inject.Inject
import ru.h1karo.sharecontrol.command.CommandBranch
import ru.h1karo.sharecontrol.command.CommandContext
import ru.h1karo.sharecontrol.updates.SelectionInput
import ru.h1karo.sharecontrol.updates.SelectionResult
import ru.h1karo.sharecontrol.updates.UpdateCheckService
import ru.h1karo.sharecontrol.updates.UpdateEnvironment
import ru.h1karo.sharecontrol.updates.UpdatePermissions
import java.util.Locale

/** Handles the feature-owned `/sc update check` command. */
internal class UpdateCheckCommand
    @Inject
    constructor(
        private val environment: UpdateEnvironment,
        private val service: UpdateCheckService,
    ) : CommandBranch {
        override fun execute(
            context: CommandContext,
            arguments: List<String>,
        ): Boolean {
            val locale = context.locale
            val immediateReply =
                when {
                    !isCheckCommand(arguments) -> usage(locale)
                    !context.hasPermission(PERMISSION) -> permissionDenied(locale)
                    else -> null
                }

            if (immediateReply != null) {
                context.reply(immediateReply)
            } else {
                val input = environment.selectionInput()
                if (input == null) {
                    context.reply(environmentUnavailable(locale))
                } else {
                    service
                        .check(input)
                        .thenAccept { result ->
                            context.reply(commandResult(input, result, locale))
                        }
                }
            }

            return true
        }

        private fun isCheckCommand(arguments: List<String>): Boolean =
            arguments.size == 1 && arguments.single().equals("check", ignoreCase = true)

        private fun commandResult(
            input: SelectionInput,
            result: SelectionResult,
            locale: Locale,
        ): String =
            when (result) {
                is SelectionResult.Update -> updateAvailable(result, locale)
                is SelectionResult.Current -> current(input, locale)
                SelectionResult.NoCompatibleBuild -> noCompatibleBuild(locale)
                is SelectionResult.Unavailable -> sourceUnavailable(locale)
            }

        private fun isRussian(locale: Locale): Boolean = locale.language.lowercase(Locale.ROOT) == "ru"

        private fun usage(locale: Locale): String =
            if (isRussian(locale)) {
                "Использование: /sc update check"
            } else {
                "Usage: /sc update check"
            }

        private fun permissionDenied(locale: Locale): String =
            if (isRussian(locale)) {
                "$PREFIX Недостаточно прав. Требуется $PERMISSION."
            } else {
                "$PREFIX You do not have permission. Required: $PERMISSION."
            }

        private fun environmentUnavailable(locale: Locale): String =
            if (isRussian(locale)) {
                "Невозможно проверить обновления: не удалось определить сборку Paper."
            } else {
                "Cannot check for updates because the Paper build is unknown."
            }

        private fun updateAvailable(
            update: SelectionResult.Update,
            locale: Locale,
        ): String =
            if (isRussian(locale)) {
                "Доступно обновление ShareControl ${update.version}: ${update.artifact.file}."
            } else {
                "ShareControl update ${update.version} is available: ${update.artifact.file}."
            }

        private fun current(
            input: SelectionInput,
            locale: Locale,
        ): String =
            if (isRussian(locale)) {
                "Установленная версия ShareControl ${input.installedVersion} актуальна для этого сервера."
            } else {
                "Installed ShareControl ${input.installedVersion} is current for this server."
            }

        private fun noCompatibleBuild(locale: Locale): String =
            if (isRussian(locale)) {
                "Совместимое обновление ShareControl для этого сервера не найдено."
            } else {
                "No compatible ShareControl update was found for this server."
            }

        private fun sourceUnavailable(locale: Locale): String =
            if (isRussian(locale)) {
                "Не удалось проверить обновления ShareControl. Повторите попытку позже."
            } else {
                "Could not check for ShareControl updates. Try again later."
            }

        companion object {
            const val PERMISSION = UpdatePermissions.UPDATE_CHECK
            const val PREFIX = "[ShareControl]"
        }
    }

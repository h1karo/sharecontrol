// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.updates.command

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import ru.h1karo.sharecontrol.command.CommandContext
import ru.h1karo.sharecontrol.updates.Artifact
import ru.h1karo.sharecontrol.updates.PlatformVersion
import ru.h1karo.sharecontrol.updates.SelectionInput
import ru.h1karo.sharecontrol.updates.SelectionResult
import ru.h1karo.sharecontrol.updates.TestedEnvironment
import ru.h1karo.sharecontrol.updates.UpdateCheckService
import ru.h1karo.sharecontrol.updates.UpdateEnvironment
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.logging.Logger

internal class UpdateCheckCommandTest {
    @Test
    fun denialIsLocalizedAndDoesNotReadEnvironmentOrStartAServiceCheck() {
        val environmentCalls = AtomicInteger()
        val lookupCalls = AtomicInteger()
        val service =
            UpdateCheckService(Logger.getAnonymousLogger()) {
                lookupCalls.incrementAndGet()
                SelectionResult.Current("3.9.9")
            }

        try {
            val command =
                UpdateCheckCommand(
                    UpdateEnvironment {
                        environmentCalls.incrementAndGet()
                        INPUT
                    },
                    service,
                )
            val cases =
                listOf(
                    Locale.ENGLISH to
                        "${UpdateCheckCommand.PREFIX} You do not have permission. Required: " +
                        "${UpdateCheckCommand.PERMISSION}.",
                    Locale.forLanguageTag("ru") to
                        "${UpdateCheckCommand.PREFIX} Недостаточно прав. Требуется " +
                        "${UpdateCheckCommand.PERMISSION}.",
                )

            for ((locale, expected) in cases) {
                val context = TestCommandContext(locale = locale, permitted = false)

                assertTrue(command.execute(context, listOf("check")))
                assertEquals(listOf(expected), context.replies)
                assertEquals(listOf(UpdateCheckCommand.PERMISSION), context.checkedPermissions)
                val prefixOccurrences =
                    context.replies
                        .single()
                        .windowed(UpdateCheckCommand.PREFIX.length)
                        .count { it == UpdateCheckCommand.PREFIX }
                assertEquals(1, prefixOccurrences)
            }

            assertEquals(0, environmentCalls.get())
            assertEquals(0, lookupCalls.get())
        } finally {
            service.close()
        }
    }

    @Test
    fun unknownBuildDoesNotStartAServiceCheck() {
        val lookupCalls = AtomicInteger()
        val service =
            UpdateCheckService(Logger.getAnonymousLogger()) {
                lookupCalls.incrementAndGet()
                SelectionResult.Current("3.9.9")
            }

        try {
            val command = UpdateCheckCommand(UpdateEnvironment { null }, service)
            val context = TestCommandContext()

            assertTrue(command.execute(context, listOf("check")))
            assertEquals("Cannot check for updates because the Paper build is unknown.", context.replies.single())
            assertEquals(listOf(UpdateCheckCommand.PERMISSION), context.checkedPermissions)
            assertEquals(0, lookupCalls.get())
        } finally {
            service.close()
        }
    }

    @Test
    fun reportsAllFourOutcomesInEnglishAndRussian() {
        val artifact =
            Artifact(
                file = "ShareControl-Paper26.3.jar",
                sha256 = "a".repeat(64),
                minimumJava = 25,
                testedEnvironments = listOf(TestedEnvironment("26.3", INPUT.platform, "25.0.1")),
            )
        val outcomes =
            listOf(
                Triple(
                    SelectionResult.Update("4.1.0", artifact),
                    "ShareControl update 4.1.0 is available: ShareControl-Paper26.3.jar.",
                    "Доступно обновление ShareControl 4.1.0: ShareControl-Paper26.3.jar.",
                ),
                Triple(
                    SelectionResult.Current("3.9.9"),
                    "Installed ShareControl 4.0.0 is current for this server.",
                    "Установленная версия ShareControl 4.0.0 актуальна для этого сервера.",
                ),
                Triple(
                    SelectionResult.NoCompatibleBuild,
                    "No compatible ShareControl update was found for this server.",
                    "Совместимое обновление ShareControl для этого сервера не найдено.",
                ),
                Triple(
                    SelectionResult.Unavailable("source offline"),
                    "Could not check for ShareControl updates. Try again later.",
                    "Не удалось проверить обновления ShareControl. Повторите попытку позже.",
                ),
            )

        for ((result, english, russian) in outcomes) {
            assertEquals(english, commandReply(result, Locale.ENGLISH))
            assertEquals(russian, commandReply(result, Locale.forLanguageTag("ru")))
        }
    }

    @Test
    fun acceptsCaseInsensitiveCheckSubcommand() {
        val service = UpdateCheckService(Logger.getAnonymousLogger()) { SelectionResult.NoCompatibleBuild }

        try {
            val command = UpdateCheckCommand(UpdateEnvironment { INPUT }, service)
            val context = TestCommandContext()

            assertTrue(command.execute(context, listOf("CHECK")))
            assertTrue(context.replyLatch.await(5, TimeUnit.SECONDS))
            assertEquals("No compatible ShareControl update was found for this server.", context.replies.single())
        } finally {
            service.close()
        }
    }

    private fun commandReply(
        result: SelectionResult,
        locale: Locale,
    ): String {
        val service = UpdateCheckService(Logger.getAnonymousLogger()) { result }

        try {
            val command = UpdateCheckCommand(UpdateEnvironment { INPUT }, service)
            val context = TestCommandContext(locale = locale)

            assertTrue(command.execute(context, listOf("check")))
            assertTrue(context.replyLatch.await(5, TimeUnit.SECONDS))

            return context.replies.single()
        } finally {
            service.close()
        }
    }

    private class TestCommandContext(
        override val locale: Locale = Locale.ENGLISH,
        private val permitted: Boolean = true,
    ) : CommandContext {
        val replies = mutableListOf<String>()
        val replyLatch = CountDownLatch(1)
        val checkedPermissions = mutableListOf<String>()

        override fun hasPermission(permission: String): Boolean {
            checkedPermissions += permission
            return permitted
        }

        override fun reply(message: String) {
            replies += message
            replyLatch.countDown()
        }
    }

    private companion object {
        val INPUT =
            SelectionInput(
                platform = PlatformVersion(type = "paper", version = "265"),
                minecraftVersion = "26.3",
                javaFeature = 25,
                channel = "stable",
                installedVersion = "4.0.0",
            )
    }
}

// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.updates.command

import com.google.inject.Guice
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import ru.h1karo.sharecontrol.command.CommandAuthorizer
import ru.h1karo.sharecontrol.command.CommandContext
import ru.h1karo.sharecontrol.messages.Message
import ru.h1karo.sharecontrol.messages.MessageService
import ru.h1karo.sharecontrol.messages.MessagesModule
import ru.h1karo.sharecontrol.updates.Artifact
import ru.h1karo.sharecontrol.updates.PlatformVersion
import ru.h1karo.sharecontrol.updates.SelectionInput
import ru.h1karo.sharecontrol.updates.SelectionResult
import ru.h1karo.sharecontrol.updates.TestedEnvironment
import ru.h1karo.sharecontrol.updates.UpdateCheckService
import ru.h1karo.sharecontrol.updates.UpdateEnvironment
import ru.h1karo.sharecontrol.updates.UpdateMessageTestModule
import ru.h1karo.sharecontrol.updates.guice.TestUpdatePlatform
import java.util.ArrayDeque
import java.util.Locale
import java.util.concurrent.AbstractExecutorService
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.logging.Logger

internal class UpdateCheckCommandTest {
    @Test
    fun denialIsLocalizedAndDoesNotReadEnvironmentOrSubmitServiceWork() {
        val environmentCalls = AtomicInteger()
        val lookupCalls = AtomicInteger()
        val executor = RecordingExecutor()
        val service =
            UpdateCheckService(Logger.getAnonymousLogger(), executor) {
                lookupCalls.incrementAndGet()
                SelectionResult.Current("3.9.9")
            }

        try {
            val command =
                createCommand(
                    UpdateEnvironment {
                        environmentCalls.incrementAndGet()
                        INPUT
                    },
                    service,
                )
            val cases =
                listOf(
                    Locale.ENGLISH to
                        "[ShareControl] You do not have permission. Required: " +
                        "${UpdateCheckCommand.PERMISSION}.",
                    Locale.forLanguageTag("ru") to
                        "[ShareControl] Недостаточно прав. Требуется " +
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
                        .windowed("[ShareControl]".length)
                        .count { it == "[ShareControl]" }
                assertEquals(1, prefixOccurrences)
            }

            assertEquals(0, environmentCalls.get())
            assertEquals(0, lookupCalls.get())
            assertEquals(0, executor.submittedCount)
        } finally {
            service.close()
        }
    }

    @Test
    fun serviceCheckSubmitsWorkToTheRecordingExecutor() {
        val lookupCalls = AtomicInteger()
        val executor = RecordingExecutor()
        val service =
            UpdateCheckService(Logger.getAnonymousLogger(), executor) {
                lookupCalls.incrementAndGet()
                SelectionResult.NoCompatibleBuild
            }

        try {
            val result = service.check(INPUT)

            assertEquals(1, executor.submittedCount)
            assertEquals(0, lookupCalls.get())
            executor.runPending()
            assertEquals(SelectionResult.NoCompatibleBuild, result.toCompletableFuture().get())
            assertEquals(1, lookupCalls.get())
        } finally {
            service.close()
        }
    }

    @Test
    fun unavailableEnvironmentReturnsLocalizedReplyWithoutStartingAServiceCheck() {
        val executor = RecordingExecutor()
        val service = UpdateCheckService(Logger.getAnonymousLogger(), executor) { SelectionResult.Current("3.9.9") }

        try {
            val command = createCommand(UpdateEnvironment { null }, service)
            val replies =
                mapOf(
                    Locale.ENGLISH to
                        "Cannot check for updates because this server is unsupported " +
                        "or required version information is unavailable.",
                    Locale.forLanguageTag("ru") to
                        "Не удалось проверить обновления: сервер не поддерживается " +
                        "или недоступна необходимая информация о версиях.",
                )
            for ((locale, reply) in replies) {
                val context = TestCommandContext(locale = locale)
                assertTrue(command.execute(context, listOf("check")))
                assertEquals(reply, context.replies.single())
                assertEquals(listOf(UpdateCheckCommand.PERMISSION), context.checkedPermissions)
            }
            assertEquals(0, executor.submittedCount)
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
                    "ShareControl update 4.1.0 is available: " +
                        "ShareControl-Paper26.3.jar.",
                    "Доступно обновление ShareControl 4.1.0: " +
                        "ShareControl-Paper26.3.jar.",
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
    fun replacingRefreshDiscardsAnAlreadyQueuedReplyButAllowsTheNextCommand() {
        val queue = LinkedBlockingQueue<Runnable>()
        val context = TestCommandContext()
        UpdateCheckService(Logger.getAnonymousLogger()) { SelectionResult.NoCompatibleBuild }.use { service ->
            val command =
                UpdateCheckCommand(
                    environment = UpdateEnvironment { INPUT },
                    service = service,
                    authorizer = CommandAuthorizer(),
                    platform = TestUpdatePlatform { queue.add(it) },
                )
            command.execute(context, listOf("check"))
            val queued = checkNotNull(queue.poll(5, TimeUnit.SECONDS))
            service.invalidate()
            queued.run()
            assertTrue(context.replies.isEmpty())

            command.execute(context, listOf("check"))
            checkNotNull(queue.poll(5, TimeUnit.SECONDS)).run()
            assertEquals(listOf("No compatible ShareControl update was found for this server."), context.replies)
        }
    }

    @Test
    fun acceptsCaseInsensitiveCheckSubcommand() {
        val service = UpdateCheckService(Logger.getAnonymousLogger()) { SelectionResult.NoCompatibleBuild }

        try {
            val command = createCommand(UpdateEnvironment { INPUT }, service)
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
            val command = createCommand(UpdateEnvironment { INPUT }, service)
            val context = TestCommandContext(locale = locale)

            assertTrue(command.execute(context, listOf("check")))
            assertTrue(context.replyLatch.await(5, TimeUnit.SECONDS))

            return context.replies.single()
        } finally {
            service.close()
        }
    }

    private fun createCommand(
        environment: UpdateEnvironment,
        service: UpdateCheckService,
    ): UpdateCheckCommand =
        UpdateCheckCommand(
            environment = environment,
            service = service,
            authorizer = CommandAuthorizer(),
            platform = TestUpdatePlatform(),
        )

    private class RecordingExecutor : AbstractExecutorService() {
        private val pending = ArrayDeque<Runnable>()
        private var stopped = false

        var submittedCount = 0
            private set

        override fun execute(command: Runnable) {
            check(!stopped) { "Executor is shut down" }
            submittedCount += 1
            pending.addLast(command)
        }

        fun runPending() {
            pending.removeFirst().run()
        }

        override fun shutdown() {
            stopped = true
        }

        override fun shutdownNow(): MutableList<Runnable> {
            stopped = true
            val remaining = pending.toMutableList()
            pending.clear()
            return remaining
        }

        override fun isShutdown(): Boolean = stopped

        override fun isTerminated(): Boolean = stopped && pending.isEmpty()

        override fun awaitTermination(
            timeout: Long,
            unit: TimeUnit,
        ): Boolean = isTerminated
    }

    private class TestCommandContext(
        private val locale: Locale = Locale.ENGLISH,
        private val permitted: Boolean = true,
    ) : CommandContext {
        private val messages =
            Guice.createInjector(MessagesModule(), UpdateMessageTestModule()).getInstance(MessageService::class.java)
        val replies = mutableListOf<String>()
        val replyLatch = CountDownLatch(1)
        val checkedPermissions = mutableListOf<String>()

        override fun hasPermission(permission: String): Boolean {
            checkedPermissions += permission
            return permitted
        }

        override fun reply(message: Message) {
            replies += messages.resolve(message, locale).plainText()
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

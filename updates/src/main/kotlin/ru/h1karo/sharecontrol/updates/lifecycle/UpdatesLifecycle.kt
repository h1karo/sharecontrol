// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.updates.lifecycle

import com.google.inject.Inject
import com.google.inject.name.Named
import ru.h1karo.sharecontrol.messages.Message
import ru.h1karo.sharecontrol.messages.MessageCause
import ru.h1karo.sharecontrol.messages.MessageChannel
import ru.h1karo.sharecontrol.messages.MessageService
import ru.h1karo.sharecontrol.runtime.LifecycleComponent
import ru.h1karo.sharecontrol.updates.SelectionInput
import ru.h1karo.sharecontrol.updates.SelectionResult
import ru.h1karo.sharecontrol.updates.UpdateCheckService
import ru.h1karo.sharecontrol.updates.UpdateEnvironment
import ru.h1karo.sharecontrol.updates.UpdatePermissions
import ru.h1karo.sharecontrol.updates.UpdatePlatform
import ru.h1karo.sharecontrol.updates.UpdateSettings
import ru.h1karo.sharecontrol.updates.command.UpdateCheckCommand.Companion.ENVIRONMENT_UNAVAILABLE
import ru.h1karo.sharecontrol.updates.updateMessage
import ru.h1karo.sharecontrol.updates.updateResultMessage
import java.util.logging.Logger

/** Owns the update schedule, join subscription and shared service for one enablement. */
internal class UpdatesLifecycle
    @Inject
    constructor(
        private val environment: UpdateEnvironment,
        private val service: UpdateCheckService,
        private val platform: UpdatePlatform,
        private val messages: MessageService,
        @Named("sharecontrol.updates") private val logger: Logger,
    ) : LifecycleComponent {
        private var joins: AutoCloseable? = null
        private var subscription: AutoCloseable? = null
        private var settings: UpdateSettings? = null

        @Volatile
        private var timer: AutoCloseable? = null

        @Suppress("TooGenericExceptionCaught")
        override fun start() {
            try {
                joins = platform.onJoin(::notice)
                subscription = platform.observeSettings(::prepare)
            } catch (failure: Throwable) {
                runCatching { stop() }.exceptionOrNull()?.let(failure::addSuppressed)
                throw failure
            }
        }

        private fun prepare(candidate: UpdateSettings): Runnable {
            val previous = settings
            val sameInterval = previous?.intervalMinutes == candidate.intervalMinutes
            if (sameInterval && previous.backgroundChecks == candidate.backgroundChecks) {
                return Runnable { settings = candidate }
            }

            // Registration can fail. Leave the old schedule and requests intact until it succeeds.
            val next =
                if (candidate.backgroundChecks) {
                    platform.repeat(candidate.intervalMinutes, ::startCheck)
                } else {
                    null
                }
            return Runnable { replaceSchedule(candidate, next) }
        }

        private fun replaceSchedule(
            candidate: UpdateSettings,
            next: AutoCloseable?,
        ) {
            timer?.close()
            timer = next
            settings = candidate
            service.invalidate()

            if (candidate.backgroundChecks) {
                startCheck()
            }
        }

        private fun notice(hasPermission: (String) -> Boolean): Message? {
            if (settings?.notifyOnJoin != true || !hasPermission(UpdatePermissions.NOTIFY_UPDATE)) {
                return null
            }

            return environment.selectionInput()?.let(::cachedNotice)
        }

        private fun cachedNotice(input: SelectionInput): Message? {
            val result = service.cached(input) as? SelectionResult.Update ?: return null
            return updateResultMessage(input, result).copy(cause = MessageCause.STANDALONE_NOTICE)
        }

        private fun startCheck() {
            val owner = timer ?: return
            val input = environment.selectionInput()
            if (input == null) {
                logger.warning(renderLog(updateMessage(ENVIRONMENT_UNAVAILABLE)))
                return
            }

            service
                .check(input)
                .thenAccept { result ->
                    if (timer === owner) {
                        logResult(input, result)
                    }
                }
        }

        override fun stop() {
            settings = null
            subscription?.close()
            val previous = timer
            timer = null
            previous?.close()
            joins?.close()
            service.close()
        }

        private fun logResult(
            input: SelectionInput,
            result: SelectionResult,
        ) {
            // The shared service records each source failure.
            if (result !is SelectionResult.Unavailable) {
                logger.info(renderLog(updateResultMessage(input, result)))
            }
        }

        private fun renderLog(message: Message): String {
            val logMessage = message.copy(channel = MessageChannel.LOG)
            return messages.resolve(logMessage, null).plainText()
        }
    }

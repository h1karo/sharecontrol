// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.updates.lifecycle

import com.google.inject.Inject
import com.google.inject.name.Named
import ru.h1karo.sharecontrol.messages.Message
import ru.h1karo.sharecontrol.messages.MessageChannel
import ru.h1karo.sharecontrol.messages.MessageService
import ru.h1karo.sharecontrol.runtime.LifecycleComponent
import ru.h1karo.sharecontrol.updates.SelectionInput
import ru.h1karo.sharecontrol.updates.SelectionResult
import ru.h1karo.sharecontrol.updates.UpdateCheckService
import ru.h1karo.sharecontrol.updates.UpdateEnvironment
import ru.h1karo.sharecontrol.updates.command.UpdateCheckCommand.Companion.ENVIRONMENT_UNAVAILABLE
import ru.h1karo.sharecontrol.updates.updateMessage
import ru.h1karo.sharecontrol.updates.updateResultMessage
import java.util.concurrent.atomic.AtomicBoolean
import java.util.logging.Logger

/** Starts one non-blocking version check and owns the shared check service's shutdown. */
internal class UpdatesLifecycle
    @Inject
    constructor(
        private val environment: UpdateEnvironment,
        private val service: UpdateCheckService,
        private val messages: MessageService,
        @Named("sharecontrol.updates") private val logger: Logger,
    ) : LifecycleComponent {
        private val active = AtomicBoolean(false)

        @Suppress("TooGenericExceptionCaught")
        override fun start() {
            active.set(true)
            try {
                startCheck()
            } catch (failure: Throwable) {
                runCatching { stop() }.exceptionOrNull()?.let(failure::addSuppressed)
                throw failure
            }
        }

        private fun startCheck() {
            val input = environment.selectionInput()
            if (input == null) {
                logger.warning(renderLog(updateMessage(ENVIRONMENT_UNAVAILABLE)))
                return
            }

            service
                .check(input)
                .thenAccept { result ->
                    if (active.get()) {
                        logStartupResult(input, result)
                    }
                }
        }

        override fun stop() {
            active.set(false)
            service.close()
        }

        private fun logStartupResult(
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

// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.updates.lifecycle

import com.google.inject.Inject
import com.google.inject.name.Named
import ru.h1karo.sharecontrol.messages.Message
import ru.h1karo.sharecontrol.messages.MessageService
import ru.h1karo.sharecontrol.runtime.LifecycleComponent
import ru.h1karo.sharecontrol.updates.UpdateCheckService
import ru.h1karo.sharecontrol.updates.UpdateCleanup
import ru.h1karo.sharecontrol.updates.UpdateEnvironment
import ru.h1karo.sharecontrol.updates.UpdateMessages.ENVIRONMENT_UNAVAILABLE
import ru.h1karo.sharecontrol.updates.UpdateMessages.updateMessage
import ru.h1karo.sharecontrol.updates.UpdateMessages.updateResultMessage
import ru.h1karo.sharecontrol.updates.UpdatePermissions
import ru.h1karo.sharecontrol.updates.UpdatePlatform
import ru.h1karo.sharecontrol.updates.release.SelectionInput
import ru.h1karo.sharecontrol.updates.release.SelectionResult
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
        private val schedule = UpdateSchedule(platform, service, ::startCheck)
        private var stopped = false

        @Suppress("TooGenericExceptionCaught")
        override fun start() {
            try {
                joins = platform.onJoin(::notice)
                check(!stopped)
                subscription = platform.observeSettings(schedule::prepare)
                check(!stopped)
            } catch (failure: Throwable) {
                release(UpdateCleanup(failure))
            }
        }

        private fun notice(checkPermission: (String) -> Boolean): Message? {
            if (!schedule.notifyOnJoin) {
                return null
            }

            val granted = checkPermission(UpdatePermissions.NOTIFY_UPDATE)
            return if (granted) environment.selectionInput()?.let(::cachedNotice) else null
        }

        private fun cachedNotice(input: SelectionInput): Message? {
            val result = service.cached(input) as? SelectionResult.Update ?: return null
            return updateResultMessage(input, result).copy(cause = Message.Cause.STANDALONE_NOTICE)
        }

        private fun startCheck() {
            val input = environment.selectionInput()

            if (input == null) {
                logger.warning(renderLog(updateMessage(ENVIRONMENT_UNAVAILABLE)))
                return
            }

            service.checkAndDeliver(input) { result -> logResult(input, result) }
        }

        override fun stop() {
            if (!stopped) {
                release(UpdateCleanup())
            }
        }

        private fun release(cleanup: UpdateCleanup) {
            stopped = true
            val observer = subscription
            val listener = joins
            subscription = null
            joins = null
            schedule.deactivate()
            // A detach callback can drain deliveries queued before shutdown.
            cleanup.attempt { service.invalidate() }
            cleanup.attempt { observer?.close() }
            schedule.detach(cleanup)
            cleanup.attempt { listener?.close() }
            cleanup.attempt { service.close() }
            cleanup.finish()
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
            val logMessage = message.copy(channel = Message.Channel.LOG)
            return messages.resolve(logMessage, null).plainText()
        }
    }

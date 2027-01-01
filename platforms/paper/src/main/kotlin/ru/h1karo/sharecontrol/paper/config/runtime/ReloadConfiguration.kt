// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.config.runtime

import com.google.inject.Inject
import ru.h1karo.sharecontrol.paper.config.PluginConfigurationException
import ru.h1karo.sharecontrol.updates.PreparedUpdateChange
import java.io.IOException

/** Completes a server-thread reload for every caller. */
internal class ReloadConfiguration
    @Inject
    constructor(
        private val configuration: PaperConfiguration,
        listeners: Set<@JvmSuppressWildcards ConfigurationReloadListener>,
    ) {
        private val listeners = listeners.toList()

        /**
         * Returns the catalog warning count after publication, schedule activation and notification.
         * Activation and subscriber failures propagate with the new pair still active.
         *
         * @throws RejectedException if preparation fails. The previous pair remains active.
         */
        fun reload(): Int = configuration.withExclusiveChange(::applyCandidate)

        private fun applyCandidate(): Int {
            val candidate: PaperConfiguration.Snapshot
            val updates: PreparedUpdateChange?
            try {
                candidate = configuration.loadCandidate()
                updates = configuration.prepareUpdates(candidate.settings.updates)
            } catch (failure: UpdateScheduleException) {
                reject(failure)
            } catch (failure: PluginConfigurationException) {
                reject(failure)
            } catch (failure: IOException) {
                reject(failure)
            }

            updates.use { change ->
                configuration.publish(candidate)
                change?.activate()
            }

            configuration.reportDiagnostics(candidate)
            listeners.forEach(ConfigurationReloadListener::onConfigurationReload)
            return candidate.messages.diagnostics.size
        }

        private fun reject(failure: Exception): Nothing {
            val detail = failure.message ?: failure.javaClass.simpleName
            configuration.reportRejection(detail)
            throw RejectedException(detail, failure)
        }

        class RejectedException(
            val detail: String,
            cause: Exception,
        ) : IllegalStateException(detail, cause)
    }

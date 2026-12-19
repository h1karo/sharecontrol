// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.updates.lifecycle

import com.google.inject.Inject
import com.google.inject.name.Named
import ru.h1karo.sharecontrol.runtime.LifecycleComponent
import ru.h1karo.sharecontrol.updates.SelectionInput
import ru.h1karo.sharecontrol.updates.SelectionResult
import ru.h1karo.sharecontrol.updates.UpdateCheckService
import ru.h1karo.sharecontrol.updates.UpdateEnvironment
import java.util.concurrent.atomic.AtomicBoolean
import java.util.logging.Logger

/** Starts one non-blocking version check and owns the shared check service's shutdown. */
internal class UpdatesLifecycle
    @Inject
    constructor(
        private val environment: UpdateEnvironment,
        private val service: UpdateCheckService,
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
                logger.warning(
                    "Cannot check for updates because this server is unsupported " +
                        "or required version information is unavailable.",
                )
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
            when (result) {
                is SelectionResult.Update -> {
                    logger.info("ShareControl update ${result.version} is available: ${result.artifact.file}.")
                }

                is SelectionResult.Current -> {
                    logger.info("Installed ShareControl ${input.installedVersion} is current for this server.")
                }

                SelectionResult.NoCompatibleBuild -> {
                    logger.info("No compatible ShareControl update was found for this server.")
                }

                is SelectionResult.Unavailable -> {
                    Unit
                } // The shared service logs each failed lookup.
            }
        }
    }

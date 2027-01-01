// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.lifecycle

import com.google.inject.Inject
import com.google.inject.Provider
import com.google.inject.Singleton
import ru.h1karo.sharecontrol.runtime.PluginRuntime
import ru.h1karo.sharecontrol.runtime.StartupCompletion

/** Joins runtime startup and the first command publication on Paper's lifecycle thread. */
@Singleton
internal class PaperStartup
    @Inject
    constructor(
        private val runtime: PluginRuntime,
        private val completion: Provider<StartupCompletion>,
    ) {
        private var runtimeStarted = false
        private var commandsReady = false

        fun start() {
            runtime.start()
            runtimeStarted = true
            duringStartup { finishStartup() }
        }

        fun stop() {
            runtimeStarted = false
            runtime.stop()
        }

        fun skipCommandPublication() {
            commandsReady = true
        }

        fun publish(
            isCurrent: () -> Boolean,
            register: () -> Unit,
        ) {
            if (!isCurrent()) {
                return
            }

            // Data reloads republish the dispatcher without repeating startup or its rollback.
            if (commandsReady) {
                register()
                return
            }

            duringStartup {
                register()
                if (isCurrent() && !commandsReady) {
                    commandsReady = true
                    finishStartup()
                }
            }
        }

        private fun finishStartup() {
            if (commandsReady && runtimeStarted) {
                completion.get().onStarted()
            }
        }

        @Suppress("TooGenericExceptionCaught")
        private fun duringStartup(action: () -> Unit) {
            try {
                action()
            } catch (failure: Throwable) {
                // A synchronous failure is still inside PluginRuntime.start and rolls back there.
                if (!runtimeStarted) {
                    throw failure
                }

                val cleanup = Cleanup(failure)
                cleanup.attempt { stop() }
                cleanup.finish()
            }
        }
    }

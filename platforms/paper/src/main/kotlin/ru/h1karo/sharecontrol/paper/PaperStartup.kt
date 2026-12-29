// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper

import com.google.inject.Inject
import com.google.inject.Provider
import com.google.inject.Singleton
import ru.h1karo.sharecontrol.paper.lifecycle.Cleanup
import ru.h1karo.sharecontrol.runtime.PluginRuntime
import ru.h1karo.sharecontrol.runtime.StartupCompletion

/** Joins runtime startup and the first command publication on Paper's lifecycle thread. */
@Singleton
internal class PaperStartup
    @Inject
    constructor(
        private val completion: Provider<StartupCompletion>,
    ) {
        private var startedRuntime: PluginRuntime? = null
        private var commandsReady = false

        fun start(runtime: PluginRuntime) {
            runtime.start()
            startedRuntime = runtime
            duringStartup { finishStartup() }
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
            if (commandsReady && startedRuntime != null) {
                completion.get().onStarted()
            }
        }

        @Suppress("TooGenericExceptionCaught")
        private fun duringStartup(action: () -> Unit) {
            try {
                action()
            } catch (failure: Throwable) {
                // A synchronous failure is still inside PluginRuntime.start and rolls back there.
                val runtime = startedRuntime ?: throw failure
                val cleanup = Cleanup(failure)
                cleanup.attempt { runtime.stop() }
                cleanup.finish()
            }
        }
    }

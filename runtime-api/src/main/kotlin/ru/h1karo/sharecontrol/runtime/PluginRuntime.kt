// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.runtime

/**
 * Runs one plugin enablement. Call [start] and [stop] serially on the platform lifecycle thread.
 * Bind independent components here and keep any required startup order inside their owner.
 */
@Suppress("TooGenericExceptionCaught")
class PluginRuntime(
    private val components: Set<LifecycleComponent>,
) {
    private val started = ArrayDeque<LifecycleComponent>()
    private var startAttempted = false

    fun start() {
        check(!startAttempted) { "Plugin runtime has already attempted startup" }
        startAttempted = true

        try {
            for (component in components) {
                component.start()
                started.addLast(component)
            }
        } catch (failure: Throwable) {
            stopStarted(failure)
        }
    }

    fun stop() {
        stopStarted()
    }

    private fun stopStarted(startFailure: Throwable? = null) {
        var failure = startFailure
        while (started.isNotEmpty()) {
            val component = started.removeLast()
            try {
                component.stop()
            } catch (stopFailure: Throwable) {
                if (failure == null) {
                    failure = stopFailure
                } else if (failure !== stopFailure) {
                    failure.addSuppressed(stopFailure)
                }
            }
        }

        failure?.let { throw it }
    }
}

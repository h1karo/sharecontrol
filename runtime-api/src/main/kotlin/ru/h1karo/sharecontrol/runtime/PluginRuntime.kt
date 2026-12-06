// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.runtime

/**
 * Runs one plugin enablement. Call [start] and [stop] serially on the platform lifecycle thread.
 * Resolves components in stage order and stops successful components in reverse order.
 */
@Suppress("TooGenericExceptionCaught")
class PluginRuntime internal constructor(
    registrations: Set<LifecycleRegistration>,
) {
    private val startupOrder = registrations.sortedBy { it.stage }
    private val started = ArrayDeque<LifecycleComponent>()
    private var startAttempted = false

    fun start() {
        check(!startAttempted) { "Plugin runtime has already attempted startup" }
        startAttempted = true

        try {
            for (registration in startupOrder) {
                val component = registration.provider.get()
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

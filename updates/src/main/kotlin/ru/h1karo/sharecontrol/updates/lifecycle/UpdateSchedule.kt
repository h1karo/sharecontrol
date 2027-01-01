// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.updates.lifecycle

import ru.h1karo.sharecontrol.updates.PreparedUpdateChange
import ru.h1karo.sharecontrol.updates.UpdateCheckService
import ru.h1karo.sharecontrol.updates.UpdateCleanup
import ru.h1karo.sharecontrol.updates.UpdatePlatform
import ru.h1karo.sharecontrol.updates.UpdateSettings

/** Serializes timer ownership on the server thread. Only the current registration may refresh. */
internal class UpdateSchedule(
    private val platform: UpdatePlatform,
    private val service: UpdateCheckService,
    private val refresh: () -> Unit,
) {
    private var active: Timer? = null
    private var pending: Change? = null
    private var stopped = false
    private var scheduleSettings: UpdateSettings? = null

    var notifyOnJoin = false
        private set

    @Suppress("TooGenericExceptionCaught")
    fun prepare(candidate: UpdateSettings): PreparedUpdateChange {
        check(!stopped && pending == null)
        val previous = scheduleSettings
        val sameInterval = previous?.intervalMinutes == candidate.intervalMinutes
        val replace = !sameInterval || previous.backgroundChecks != candidate.backgroundChecks
        val change = Change(candidate, replace)
        pending = change
        return try {
            change.register()
            change
        } catch (failure: Throwable) {
            change.close()
            throw failure
        }
    }

    private inner class Timer {
        private var handle: AutoCloseable? = null

        fun register(minutes: Int) {
            val registration = platform.repeat(minutes, ::tick)
            if (stopped) {
                registration.close()
                error("Update schedule stopped during registration")
            }

            handle = registration
        }

        fun tick() {
            if (!stopped && active === this) {
                refresh()
            }
        }

        fun retire() {
            val previous = handle
            handle = null
            previous?.close()
        }
    }

    private inner class Change(
        private val candidate: UpdateSettings,
        private val replace: Boolean,
    ) : PreparedUpdateChange {
        private var next = if (replace && candidate.backgroundChecks) Timer() else null
        private var attempted = false

        fun register() {
            next?.register(candidate.intervalMinutes)
        }

        override fun activate() {
            check(!stopped && pending === this && !attempted)
            attempted = true
            notifyOnJoin = candidate.notifyOnJoin

            if (replace) {
                val previous = active
                active = null
                scheduleSettings = null
                service.invalidate()
                previous?.retire()
                check(pending === this)
                active = next
                next = null
            }

            scheduleSettings = candidate
            if (replace) {
                active?.tick()
            }
        }

        override fun close() {
            if (pending === this) {
                pending = null
                next?.retire()
            }
        }
    }

    fun deactivate() {
        stopped = true
        notifyOnJoin = false
        scheduleSettings = null
    }

    fun detach(cleanup: UpdateCleanup) {
        val previous = active
        active = null
        cleanup.attempt { pending?.close() }
        cleanup.attempt { previous?.retire() }
    }
}

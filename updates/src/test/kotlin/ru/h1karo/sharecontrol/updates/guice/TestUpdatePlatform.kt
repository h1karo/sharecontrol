// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.updates.guice

import ru.h1karo.sharecontrol.messages.Message
import ru.h1karo.sharecontrol.updates.PreparedUpdateChange
import ru.h1karo.sharecontrol.updates.UpdatePlatform
import ru.h1karo.sharecontrol.updates.UpdateSettings
import java.util.concurrent.Executor

internal class TestUpdatePlatform(
    private val delivery: Executor = Executor(Runnable::run),
) : UpdatePlatform {
    var prepareChange: ((UpdateSettings) -> PreparedUpdateChange)? = null
    var onTimerClose: () -> Unit = {}
    var onSubscriptionClose: () -> Unit = {}
    var onJoinClose: () -> Unit = {}
    var onRegister: (() -> Unit) -> Unit = {}
    var configure: ((UpdateSettings) -> Unit)? = null
    var join: (((String) -> Boolean) -> Message?)? = null
    val timers = mutableListOf<() -> Unit>()

    override fun enqueueDelivery(task: Runnable) = delivery.execute(task)

    override fun observeSettings(prepare: (UpdateSettings) -> PreparedUpdateChange): AutoCloseable {
        prepare(UpdateSettings()).use { it.activate() }
        prepareChange = prepare
        configure = { candidate -> prepare(candidate).use { it.activate() } }
        return AutoCloseable {
            configure = null
            prepareChange = null
            onSubscriptionClose()
        }
    }

    override fun repeat(
        minutes: Int,
        refresh: () -> Unit,
    ): AutoCloseable {
        onRegister(refresh)
        timers.add(refresh)
        return AutoCloseable {
            timers.remove(refresh)
            onTimerClose()
        }
    }

    override fun onJoin(notice: (checkPermission: (String) -> Boolean) -> Message?): AutoCloseable {
        join = notice
        return AutoCloseable {
            join = null
            onJoinClose()
        }
    }
}

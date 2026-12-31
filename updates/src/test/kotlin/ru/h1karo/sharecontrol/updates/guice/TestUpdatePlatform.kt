// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.updates.guice

import ru.h1karo.sharecontrol.messages.Message
import ru.h1karo.sharecontrol.updates.UpdatePlatform
import ru.h1karo.sharecontrol.updates.UpdateSettings
import java.util.concurrent.Executor

internal class TestUpdatePlatform(
    private val delivery: Executor = Executor(Runnable::run),
) : UpdatePlatform {
    var configure: ((UpdateSettings) -> Unit)? = null
    var join: (((String) -> Boolean) -> Message?)? = null
    val timers = mutableListOf<() -> Unit>()

    override fun enqueueDelivery(task: Runnable) = delivery.execute(task)

    override fun observeSettings(prepare: (UpdateSettings) -> Runnable): AutoCloseable {
        prepare(UpdateSettings()).run()
        configure = { prepare(it).run() }
        return AutoCloseable { configure = null }
    }

    override fun repeat(
        minutes: Int,
        refresh: () -> Unit,
    ): AutoCloseable {
        timers.add(refresh)
        return AutoCloseable { timers.remove(refresh) }
    }

    override fun onJoin(notice: (checkPermission: (String) -> Boolean) -> Message?): AutoCloseable {
        join = notice
        return AutoCloseable { join = null }
    }
}

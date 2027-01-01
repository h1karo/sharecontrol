// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.lifecycle

import org.bukkit.event.HandlerList
import org.bukkit.event.Listener
import org.bukkit.plugin.java.JavaPlugin

/** One feature's handlers. Include the current listener even if Paper installs only some of its handlers. */
internal class ListenerGroup(
    private val registration: Registration,
    private val unregister: (Listener) -> Unit = HandlerList::unregisterAll,
    private val beforeDetach: () -> Unit = {},
    private val afterDetach: () -> Unit = {},
) : AutoCloseable {
    constructor(
        plugin: JavaPlugin,
        beforeDetach: () -> Unit = {},
        afterDetach: () -> Unit = {},
    ) : this(
        registration = registration(plugin),
        beforeDetach = beforeDetach,
        afterDetach = afterDetach,
    )

    fun interface Registration {
        fun register(listener: Listener)
    }

    private val attached = mutableListOf<Listener>()

    @Suppress("TooGenericExceptionCaught")
    fun attach(create: () -> List<Listener>) {
        try {
            for (listener in create()) {
                attached += listener
                registration.register(listener)
            }
        } catch (failure: Throwable) {
            detach(Cleanup(failure))
        }
    }

    override fun close() = detach(Cleanup())

    private fun detach(cleanup: Cleanup) {
        cleanup.attempt(beforeDetach)
        for (listener in attached) {
            cleanup.attempt { unregister(listener) }
        }

        attached.clear()
        cleanup.attempt(afterDetach)
        cleanup.finish()
    }

    companion object {
        fun registration(plugin: JavaPlugin) = Registration { plugin.server.pluginManager.registerEvents(it, plugin) }
    }
}

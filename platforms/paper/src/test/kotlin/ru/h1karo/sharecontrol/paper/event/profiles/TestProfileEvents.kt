// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.profiles

import org.bukkit.event.Event
import org.bukkit.event.EventHandler
import org.bukkit.event.HandlerList
import org.bukkit.event.Listener
import org.bukkit.plugin.EventExecutor
import org.bukkit.plugin.Plugin
import org.bukkit.plugin.RegisteredListener

internal class TestProfileEvents : AutoCloseable {
    private val plugin = proxy(Plugin::class.java) { method, _ -> error("Unexpected plugin call: $method") }
    private val listeners = mutableListOf<Listener>()

    fun register(listener: Listener) {
        listeners += listener
        for (method in listener.javaClass.methods) {
            val handler = method.getAnnotation(EventHandler::class.java) ?: continue
            val eventType = method.parameterTypes.single().asSubclass(Event::class.java)
            val handlers = eventType.getMethod("getHandlerList").invoke(null) as HandlerList
            handlers.register(
                RegisteredListener(
                    listener,
                    EventExecutor.create(method, eventType),
                    handler.priority,
                    plugin,
                    handler.ignoreCancelled,
                ),
            )
        }
    }

    fun dispatch(event: Event) {
        for (registration in event.handlers.registeredListeners) {
            if (registration.plugin === plugin) {
                registration.callEvent(event)
            }
        }
    }

    override fun close() {
        listeners.forEach(HandlerList::unregisterAll)
    }
}

// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.profiles

import java.lang.reflect.Proxy

internal fun <T> proxy(
    type: Class<T>,
    call: (String, Array<out Any?>) -> Any?,
): T =
    type.cast(
        Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { instance, method, args ->
            when (method.name) {
                "hashCode" -> System.identityHashCode(instance)
                "equals" -> instance === args?.single()
                else -> call(method.name, args ?: emptyArray())
            }
        },
    )

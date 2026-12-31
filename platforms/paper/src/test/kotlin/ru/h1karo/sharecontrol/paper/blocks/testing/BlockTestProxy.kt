// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks.testing

import java.lang.reflect.Proxy

internal fun <T> blockProxy(
    type: Class<T>,
    read: (String) -> Any? = { error("Unexpected call: $it") },
): T = type.cast(Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { _, method, _ -> read(method.name) })

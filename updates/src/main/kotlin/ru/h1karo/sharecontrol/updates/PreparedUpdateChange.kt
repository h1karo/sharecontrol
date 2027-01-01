// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.updates

/**
 * Server-thread change. Activate once after publication and always close, even on failure.
 * Close releases only an unadopted registration. Once adopted, the lifecycle owns it even
 * if starting the immediate check throws.
 */
interface PreparedUpdateChange : AutoCloseable {
    fun activate()

    override fun close()
}

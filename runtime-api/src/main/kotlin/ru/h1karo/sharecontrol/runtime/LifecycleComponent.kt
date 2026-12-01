// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.runtime

/**
 * Owns startup and shutdown for one feature or adapter.
 * The platform calls both methods on its lifecycle thread.
 */
interface LifecycleComponent {
    /** Acquires resources and releases any partial acquisitions if startup throws. */
    fun start()

    /** Releases resources acquired by a successful [start]. */
    fun stop()
}

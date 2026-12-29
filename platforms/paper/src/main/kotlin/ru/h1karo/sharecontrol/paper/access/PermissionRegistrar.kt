// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.access

import ru.h1karo.sharecontrol.core.access.ActionPermission

internal fun interface PermissionRegistrar {
    /**
     * Validates an existing default or installs the action and returns its release handle.
     * Throws [IllegalArgumentException] on a conflicting default. Rolls back partial installation on failure.
     */
    fun register(action: ActionPermission): AutoCloseable
}

// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.core.profiles

import ru.h1karo.sharecontrol.core.access.ActionPermission
import ru.h1karo.sharecontrol.core.access.ActionPermission.PermissionDefault
import ru.h1karo.sharecontrol.core.access.ActionPermission.PermissionSender
import ru.h1karo.sharecontrol.core.context.PlayerMode
import java.util.Locale

/** Admission permissions supplement Paper's existing permissions for initiating a mode change. */
object ProfilePermissions {
    private val byMode =
        PlayerMode.entries.associateWith { mode ->
            ActionPermission(
                "sharecontrol.mode.${mode.name.lowercase(Locale.ROOT)}",
                PermissionDefault.EVERYONE,
                setOf(PermissionSender.PLAYER),
            )
        }

    fun forMode(mode: PlayerMode): ActionPermission = byMode.getValue(mode)
}

// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.core.blocks.policy

import ru.h1karo.sharecontrol.core.access.ActionPermission
import ru.h1karo.sharecontrol.core.access.ActionPermission.PermissionDefault
import ru.h1karo.sharecontrol.core.access.ActionPermission.PermissionSender

object BlockPermissions {
    val PLACE =
        ActionPermission("sharecontrol.creative.place", PermissionDefault.EVERYONE, setOf(PermissionSender.PLAYER))
    val BYPASS_PROTECTION =
        ActionPermission(
            "sharecontrol.bypass.protected-break",
            PermissionDefault.NOBODY,
            setOf(PermissionSender.PLAYER),
        )
}

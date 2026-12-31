// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.core.restrictions.interaction

import ru.h1karo.sharecontrol.core.access.ActionPermission
import ru.h1karo.sharecontrol.core.access.ActionPermission.PermissionDefault
import ru.h1karo.sharecontrol.core.access.ActionPermission.PermissionSender

enum class ProductionAction {
    ITEM,
    BUCKET,
    FERTILIZE,
    SPAWN,
    FISH,
    SHEAR,
    FEED,
    EQUIPMENT,
    FRAME,
    INTERACT,
    DAMAGE,
    PROJECTILE,
    ;

    val permission =
        ActionPermission(
            "sharecontrol.production.${name.lowercase()}",
            PermissionDefault.EVERYONE,
            setOf(PermissionSender.PLAYER),
        )
}

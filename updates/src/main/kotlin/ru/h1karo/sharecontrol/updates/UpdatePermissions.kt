// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.updates

import ru.h1karo.sharecontrol.command.DescriptorOperatorPermission

/** Permission nodes owned by the update feature and exposed to platform descriptors. */
object UpdatePermissions {
    const val NOTIFY_UPDATE = "sharecontrol.notify.update"
    const val UPDATE_CHECK = "sharecontrol.command.update-check"

    val descriptorPermissions =
        setOf(DescriptorOperatorPermission(UPDATE_CHECK), DescriptorOperatorPermission(NOTIFY_UPDATE))
}

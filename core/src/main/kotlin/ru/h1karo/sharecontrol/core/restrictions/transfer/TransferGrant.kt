// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.core.restrictions.transfer

import ru.h1karo.sharecontrol.core.access.ActionPermission
import ru.h1karo.sharecontrol.core.access.ActionPermission.PermissionDefault
import ru.h1karo.sharecontrol.core.access.ActionPermission.PermissionSender

enum class TransferGrant(
    suffix: String,
) {
    CONTAINER("container"),
    TRADE("trade"),
    TRANSFER("transfer"),
    EQUIPMENT("equipment"),
    DROP("drop"),
    PICKUP("pickup"),
    ;

    val permission =
        ActionPermission("sharecontrol.creative.$suffix", PermissionDefault.NOBODY, setOf(PermissionSender.PLAYER))
}

// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.command.blocks

import ru.h1karo.sharecontrol.core.access.ActionPermission
import ru.h1karo.sharecontrol.core.access.ActionPermission.PermissionDefault
import ru.h1karo.sharecontrol.core.access.ActionPermission.PermissionSender

internal enum class BlockMarkCommand(
    name: String,
) {
    INSPECT("inspect"),
    MARK("mark"),
    UNMARK("unmark"),
    ;

    val permission =
        ActionPermission("sharecontrol.command.$name", PermissionDefault.OPERATORS, PermissionSender.entries.toSet())
}

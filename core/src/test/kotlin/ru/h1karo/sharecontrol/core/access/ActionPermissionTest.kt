// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.core.access

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

internal class ActionPermissionTest {
    @Test
    fun featureActionRetainsItsDefaultAndAllowedSenderKinds() {
        val action =
            ActionPermission(
                node = "sharecontrol.example.action",
                default = PermissionDefault.OPERATORS,
                allowedSenders = setOf(PermissionSender.PLAYER),
            )

        assertEquals("sharecontrol.example.action", action.node)
        assertEquals(PermissionDefault.OPERATORS, action.default)
        assertEquals(setOf(PermissionSender.PLAYER), action.allowedSenders)
    }

    @Test
    fun actionRejectsMalformedPermissionNodesAndEmptySenderSets() {
        assertThrows(IllegalArgumentException::class.java) {
            ActionPermission("sharecontrol..invalid", PermissionDefault.NOBODY, setOf(PermissionSender.PLAYER))
        }
        assertThrows(IllegalArgumentException::class.java) {
            ActionPermission("sharecontrol.action.valid", PermissionDefault.NOBODY, emptySet())
        }
    }
}

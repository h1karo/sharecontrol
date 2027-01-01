// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.core.access

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import ru.h1karo.sharecontrol.core.access.ActionAccessResult.Denied
import ru.h1karo.sharecontrol.core.access.ActionAccessResult.Denied.AccessDenialReason
import ru.h1karo.sharecontrol.core.access.ActionPermission.PermissionDefault
import ru.h1karo.sharecontrol.core.access.ActionPermission.PermissionSender

internal class ActionPermissionTest {
    @Test
    fun featureActionRetainsItsDefaultAndAllowedSenderKinds() {
        val senders = mutableSetOf(PermissionSender.PLAYER)
        val action =
            ActionPermission(
                node = "sharecontrol.example.action",
                default = PermissionDefault.OPERATORS,
                allowedSenders = senders,
            )
        senders.clear()

        assertEquals("sharecontrol.example.action", action.node)
        assertEquals(PermissionDefault.OPERATORS, action.default)
        assertEquals(setOf(PermissionSender.PLAYER), action.allowedSenders)
    }

    @Test
    fun onlyProviderFailuresCarryDiagnosticCauses() {
        assertThrows(IllegalArgumentException::class.java) {
            Denied(AccessDenialReason.PROVIDER_FAILURE)
        }
        assertThrows(IllegalArgumentException::class.java) {
            Denied(AccessDenialReason.PERMISSION_NOT_GRANTED, IllegalStateException())
        }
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

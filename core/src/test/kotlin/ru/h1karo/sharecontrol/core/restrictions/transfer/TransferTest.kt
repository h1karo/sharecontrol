// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.core.restrictions.transfer

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import ru.h1karo.sharecontrol.core.access.ActionAccessResult
import ru.h1karo.sharecontrol.core.access.ActionAccessResult.Denied.AccessDenialReason
import ru.h1karo.sharecontrol.core.access.ActionPermission.PermissionDefault
import ru.h1karo.sharecontrol.core.access.ActionPermission.PermissionSender
import ru.h1karo.sharecontrol.core.profiles.ProfileMode
import ru.h1karo.sharecontrol.core.profiles.ProfileState
import ru.h1karo.sharecontrol.core.restrictions.transfer.Transfer.Endpoint
import ru.h1karo.sharecontrol.core.restrictions.transfer.Transfer.Operation
import ru.h1karo.sharecontrol.core.restrictions.transfer.TransferRequest.Decision

internal class TransferTest {
    private val creative = ProfileState(ProfileMode.CREATIVE, usableProfile = true, pendingOrQuarantined = false)
    private val survival = creative.copy(activeMode = ProfileMode.SURVIVAL)
    private val grants = TransferGrant.entries.associateWith { ActionAccessResult.Allowed }
    private val chest =
        TransferRequest(
            creative,
            admitsCreative = true,
            Transfer(Endpoint.PERSONAL, Endpoint.CONTAINER, Operation.CLICK),
            emptyMap(),
        )

    @Test
    fun permissionsStayWithTheAuthorizationSnapshot() {
        val permissions = grants.toMutableMap()
        val request = TransferRequest(creative, true, chest.transfer, permissions)
        val copy = chest.copy(permissions = permissions)
        permissions.clear()

        assertEquals(grants.keys.toList(), request.permissions.keys.toList())
        assertEquals(request, copy)
        assertEquals(request.hashCode(), copy.hashCode())
        assertEquals(Decision.ALLOW, request.decide())
        assertEquals(Decision.ALLOW, copy.decide())
        assertEquals(Decision.DENY, chest.decide())
    }

    @Test
    fun onlyExplicitGrantsAllowEachBoundary() {
        val actions =
            mapOf(
                Transfer(Endpoint.PERSONAL, Endpoint.CONTAINER, Operation.OPEN) to "container",
                Transfer(Endpoint.MERCHANT, Endpoint.PERSONAL, Operation.CLICK) to "trade",
                Transfer(Endpoint.PERSONAL, Endpoint.PLAYER, Operation.DRAG) to "transfer",
                Transfer(Endpoint.PERSONAL, Endpoint.EQUIPMENT, Operation.CLICK) to "equipment",
                Transfer(Endpoint.PERSONAL, Endpoint.GROUND, Operation.DROP) to "drop",
                Transfer(Endpoint.GROUND, Endpoint.PERSONAL, Operation.PICKUP) to "pickup",
            )
        for ((transfer, suffix) in actions) {
            val grant = transfer.required.single()
            assertEquals("sharecontrol.creative.$suffix", grant.permission.node)
            assertEquals(PermissionDefault.NOBODY, grant.permission.default)
            assertEquals(setOf(PermissionSender.PLAYER), grant.permission.allowedSenders)
            val request = chest.copy(transfer = transfer)
            assertEquals(Decision.DENY, request.copy(permissions = grants - grant).decide())
            assertEquals(Decision.ALLOW, request.copy(permissions = grants.filterKeys { it == grant }).decide())
            assertEquals(Decision.ALLOW, request.copy(profile = survival).decide())
        }
    }

    @Test
    fun grantCannotOverrideAnUnavailableProfileWorldOrAction() {
        assertEquals(Decision.DENY, chest.decide())
        val allowed = chest.copy(permissions = grants)
        assertEquals(Decision.ALLOW, allowed.decide())
        assertEquals(Decision.DENY, allowed.copy(admitsCreative = false).decide())
        val failure = ActionAccessResult.Denied(AccessDenialReason.PROVIDER_FAILURE, IllegalStateException())
        val failed = chest.copy(permissions = mapOf(TransferGrant.CONTAINER to failure))
        assertEquals(Decision.DENY, failed.decide())
        val unknown = chest.transfer.copy(operation = Operation.UNKNOWN)
        assertEquals(Decision.DENY, allowed.copy(transfer = unknown).decide())
        for (profile in listOf(creative, survival)) {
            val pending = profile.copy(pendingOrQuarantined = true)
            assertEquals(Decision.DENY, allowed.copy(profile = pending).decide())
            assertEquals(Decision.DENY, allowed.copy(profile = profile.copy(usableProfile = false)).decide())
        }
    }

    @Test
    fun onlyASettledSpectatorCanViewStorageAndCannotMoveItems() {
        val spectator = ProfileState(ProfileMode.SPECTATOR, usableProfile = false, pendingOrQuarantined = false)
        val view = chest.copy(profile = spectator, transfer = chest.transfer.copy(operation = Operation.OPEN))
        assertEquals(Decision.ALLOW, view.decide())
        val blocked = spectator.copy(pendingOrQuarantined = true)
        assertEquals(Decision.DENY, view.copy(profile = blocked).decide())
        assertEquals(Decision.DENY, chest.copy(profile = spectator, permissions = grants).decide())
    }

    @Test
    fun droppingFromAContainerRequiresBothGrantsAndDeathNeverUsesEither() {
        val drop = Transfer(Endpoint.CONTAINER, Endpoint.GROUND, Operation.DROP)
        val request = chest.copy(transfer = drop)
        assertEquals(Decision.DENY, request.copy(permissions = grants - TransferGrant.DROP).decide())
        assertEquals(Decision.DENY, request.copy(permissions = grants - TransferGrant.CONTAINER).decide())
        val death = Transfer(Endpoint.PERSONAL, Endpoint.GROUND, Operation.DEATH)
        assertEquals(Decision.SUPPRESS_REWARDS, chest.copy(transfer = death, permissions = grants).decide())
        assertEquals(Decision.ALLOW, chest.copy(transfer = death, profile = survival).decide())
    }
}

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
import java.util.UUID

internal class TransferTest {
    private val creative = ProfileState(ProfileMode.CREATIVE, usableProfile = true, pendingOrQuarantined = false)
    private val survival = creative.copy(activeMode = ProfileMode.SURVIVAL)
    private val grants = TransferGrant.entries.associateWith { ActionAccessResult.Allowed }
    private val chest =
        TransferRequest(
            UUID.randomUUID(),
            creative,
            admitsCreative = true,
            Transfer(Endpoint.PERSONAL, Endpoint.CONTAINER, Operation.CLICK),
            emptyMap(),
        )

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
            assertEquals(TransferDecision.DENY, request.copy(permissions = grants - grant).decide())
            assertEquals(TransferDecision.ALLOW, request.copy(permissions = grants.filterKeys { it == grant }).decide())
            assertEquals(TransferDecision.ALLOW, request.copy(profile = survival).decide())
        }
    }

    @Test
    fun grantCannotOverrideAnUnavailableProfileWorldOrAction() {
        assertEquals(TransferDecision.DENY, chest.decide())
        val allowed = chest.copy(permissions = grants)
        assertEquals(TransferDecision.ALLOW, allowed.decide())
        assertEquals(TransferDecision.DENY, allowed.copy(admitsCreative = false).decide())
        val failure = ActionAccessResult.Denied(AccessDenialReason.PROVIDER_FAILURE)
        val failed = chest.copy(permissions = mapOf(TransferGrant.CONTAINER to failure))
        assertEquals(TransferDecision.DENY, failed.decide())
        val unknown = chest.transfer.copy(operation = Operation.UNKNOWN)
        assertEquals(TransferDecision.DENY, allowed.copy(transfer = unknown).decide())
        for (profile in listOf(creative, survival)) {
            val pending = profile.copy(pendingOrQuarantined = true)
            assertEquals(TransferDecision.DENY, allowed.copy(profile = pending).decide())
            assertEquals(TransferDecision.DENY, allowed.copy(profile = profile.copy(usableProfile = false)).decide())
        }
    }

    @Test
    fun onlyASettledSpectatorCanViewStorageAndCannotMoveItems() {
        val spectator = ProfileState(ProfileMode.SPECTATOR, usableProfile = false, pendingOrQuarantined = false)
        val view = chest.copy(profile = spectator, transfer = chest.transfer.copy(operation = Operation.OPEN))
        assertEquals(TransferDecision.ALLOW, view.decide())
        val blocked = spectator.copy(pendingOrQuarantined = true)
        assertEquals(TransferDecision.DENY, view.copy(profile = blocked).decide())
        assertEquals(TransferDecision.DENY, chest.copy(profile = spectator, permissions = grants).decide())
    }

    @Test
    fun droppingFromAContainerRequiresBothGrantsAndDeathNeverUsesEither() {
        val drop = Transfer(Endpoint.CONTAINER, Endpoint.GROUND, Operation.DROP)
        val request = chest.copy(transfer = drop)
        assertEquals(TransferDecision.DENY, request.copy(permissions = grants - TransferGrant.DROP).decide())
        assertEquals(TransferDecision.DENY, request.copy(permissions = grants - TransferGrant.CONTAINER).decide())
        val death = Transfer(Endpoint.PERSONAL, Endpoint.GROUND, Operation.DEATH)
        assertEquals(TransferDecision.SUPPRESS_REWARDS, chest.copy(transfer = death, permissions = grants).decide())
        assertEquals(TransferDecision.ALLOW, chest.copy(transfer = death, profile = survival).decide())
    }
}
